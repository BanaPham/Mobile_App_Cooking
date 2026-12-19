import argparse
import csv
import json
from collections import Counter
from decimal import Decimal, InvalidOperation, ROUND_HALF_UP
from fractions import Fraction
from urllib.parse import quote, urlsplit

import pyodbc

CATEGORIES = {
    "mon-sang": "Món sáng",
    "mon-chinh": "Món chính",
    "mon-canh": "Món canh",
    "mon-an-vat": "Món ăn vặt",
    "do-uong": "Đồ uống",
    "mon-chay": "Món chay",
    "mon-trang-mieng": "Món tráng miệng",
}


def read_list(value):
    items = json.loads(value or "[]")
    if not isinstance(items, list):
        raise ValueError("Dữ liệu JSON phải là danh sách")
    return items


def parse_ingredient(item):
    if not isinstance(item, list) or len(item) != 4:
        return None

    name, amount, unit, note = (str(value).strip() for value in item)
    if not name or len(name) > 150 or not unit or len(unit) > 30:
        return None

    try:
        fraction = Fraction(amount.replace(",", "."))
        quantity = (
            Decimal(fraction.numerator) / Decimal(fraction.denominator)
        ).quantize(Decimal("0.01"), rounding=ROUND_HALF_UP)
    except (ValueError, ZeroDivisionError, InvalidOperation):
        return None

    if fraction == 0 and unit == "vừa đủ" and note:
        return name, quantity, unit, note[:500]
    if not 0 < quantity <= Decimal("99999999.99"):
        return None
    return name, quantity, unit, note[:500]


def get_categories(cursor):
    ids = {}
    for order, (slug, name) in enumerate(CATEGORIES.items(), 1):
        existing = cursor.execute(
            "SELECT category_id FROM dbo.Categories WHERE slug = ?", slug
        ).fetchone()
        if existing:
            ids[slug] = existing[0]
        else:
            ids[slug] = cursor.execute(
                """
                INSERT INTO dbo.Categories (name, slug, display_order)
                OUTPUT INSERTED.category_id
                VALUES (?, ?, ?)
                """,
                name, slug, order,
            ).fetchone()[0]
    return ids


def get_ingredient_id(cursor, name, unit):
    existing = cursor.execute(
        "SELECT ingredient_id FROM dbo.Ingredients WHERE name = ?", name
    ).fetchone()
    if existing:
        return existing[0]

    return cursor.execute(
        """
        INSERT INTO dbo.Ingredients (name, category_group, default_unit)
        OUTPUT INSERTED.ingredient_id
        VALUES (?, ?, ?)
        """,
        name, "Chưa phân loại", unit,
    ).fetchone()[0]


def import_recipes(cursor, rows, public):
    authors = [
        row[0] for row in cursor.execute(
            """
            SELECT TOP (10) user_id
            FROM dbo.Users
            WHERE email LIKE 'seed.vietapp.[0-9][0-9][0-9]@example.invalid'
            ORDER BY email
            """
        ).fetchall()
    ]
    if len(authors) != 10:
        raise ValueError("Không tìm thấy đủ 10 tài khoản mẫu trong CookingAppDB.")

    category_ids = get_categories(cursor)
    stats = Counter()
    visibility, status = ("PUBLIC", "PUBLISHED") if public else ("PRIVATE", "DRAFT")

    for row in rows:
        title = row["title"].strip()
        category = row["category"].strip()
        if not title or len(title) > 200 or category not in category_ids:
            stats["Bỏ qua do tên hoặc danh mục"] += 1
            continue

        try:
            minutes = int(row["minutes"])
            servings = int(row["servings"])
            steps = [
                step.strip() for step in read_list(row["steps_json"])
                if isinstance(step, str) and step.strip()
            ]
            raw_ingredients = read_list(row["ingredients_json"])
            ingredients = [
                parsed for item in raw_ingredients
                if (parsed := parse_ingredient(item)) is not None
            ]
        except (ValueError, TypeError):
            stats["Bỏ qua do thiếu thời gian, khẩu phần hoặc JSON lỗi"] += 1
            continue

        if not 0 <= minutes <= 2147483647 or not 1 <= servings <= 2147483647:
            stats["Bỏ qua do thời gian hoặc khẩu phần không hợp lệ"] += 1
            continue
        if not steps or not ingredients:
            stats["Bỏ qua do thiếu bước làm hoặc nguyên liệu hợp lệ"] += 1
            continue

        source_image = row["image_reference"].strip()
        # image_url is VARCHAR, so keep Unicode filenames as UTF-8 URL escapes.
        image = quote(source_image, safe=":/?#[]@!$&'()*+,;=%")
        if not image.startswith("https://") or len(image) > 2048:
            image = None
        existing = cursor.execute(
            "SELECT TOP (1) recipe_id, image_url FROM dbo.Recipes WHERE title = ?", title
        ).fetchone()
        if existing:
            legacy_image = source_image.encode("cp1252", errors="replace").decode("cp1252")
            if image and legacy_image != source_image and existing[1] == legacy_image:
                changed = cursor.execute(
                    "UPDATE dbo.Recipes SET image_url = ? WHERE recipe_id = ? AND image_url = ?",
                    image, existing[0], legacy_image,
                ).rowcount
                stats["Ảnh cũ đã sửa mã hóa"] += max(0, changed)
            stats["Bỏ qua do tên món đã tồn tại"] += 1
            continue

        author_id = authors[stats["Món đã nhập"] % len(authors)]
        recipe_id = cursor.execute(
            """
            INSERT INTO dbo.Recipes (
                author_id, title, description, image_url, cook_time_mins,
                default_servings, difficulty, visibility, status
            )
            OUTPUT INSERTED.recipe_id
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
            """,
            author_id, title, row["description"] or None, image, minutes,
            servings, (row["difficulty"].strip() or "Chưa rõ")[:20],
            visibility, status,
        ).fetchone()[0]

        cursor.execute(
            "INSERT INTO dbo.Recipe_Categories (recipe_id, category_id) VALUES (?, ?)",
            recipe_id, category_ids[category],
        )

        cursor.executemany(
            "INSERT INTO dbo.Recipe_Steps (recipe_id, step_number, instruction) VALUES (?, ?, ?)",
            [(recipe_id, number, step) for number, step in enumerate(steps, 1)],
        )

        linked = set()
        for name, quantity, unit, note in ingredients:
            ingredient_id = get_ingredient_id(cursor, name, unit)
            if ingredient_id in linked:
                stats["Mục nguyên liệu bị bỏ qua"] += 1
                continue
            linked.add(ingredient_id)
            cursor.execute(
                """
                INSERT INTO dbo.Recipe_Ingredients
                    (recipe_id, ingredient_id, quantity, unit, note)
                VALUES (?, ?, ?, ?, ?)
                """,
                recipe_id, ingredient_id, quantity, unit, note or None,
            )

        stats["Mục nguyên liệu bị bỏ qua"] += len(raw_ingredients) - len(ingredients)
        stats["Món đã nhập"] += 1
        stats[f"  {CATEGORIES[category]}"] += 1

    return stats


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--server", required=True)
    parser.add_argument("--csv", default="review_filled.csv")
    parser.add_argument("--publish-test", action="store_true")
    args = parser.parse_args()

    with open(args.csv, encoding="utf-8-sig", newline="") as file:
        rows = list(csv.DictReader(file))

    connection = pyodbc.connect(
        "DRIVER={ODBC Driver 18 for SQL Server};"
        f"SERVER={args.server};DATABASE=CookingAppDB;"
        "Trusted_Connection=yes;TrustServerCertificate=yes;",
        autocommit=False,
    )
    try:
        stats = import_recipes(connection.cursor(), rows, args.publish_test)
        connection.commit()
    except Exception:
        connection.rollback()
        raise
    finally:
        connection.close()

    print(f"Món đã nhập: {stats.pop('Món đã nhập', 0)}")
    for label, count in stats.items():
        print(f"{label}: {count}")


if __name__ == "__main__":
    main()
