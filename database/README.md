# Nạp dữ liệu mẫu cho CookingAppDB

Hướng dẫn này dùng SQL Server, SSMS và PowerShell. Các lệnh PowerShell bên dưới chạy từ thư mục `F:\CookingApp\database`.

## Các file cần giữ

| File | Mục đích |
|---|---|
| `cooking_app_schema.sql` | Tạo database và các bảng khi cài đặt trên máy mới. |
| `migrate_recipe_calories.sql` | Bổ sung `Recipes.calories` và chép calorie từ `Recipe_Nutrition` khi nâng cấp database cũ. |
| `seed_users_community.sql` | Tạo tài khoản mẫu và dữ liệu cộng đồng. Chạy trước khi nhập món trên database mới để có tài khoản đứng tên công thức. |
| `review_filled.csv` | Dữ liệu món ăn đầu vào. Giữ bản CSV mới nhất đã chỉnh. |
| `import_recipes_sqlserver.py` | Đọc CSV và nạp dữ liệu vào sáu bảng món ăn. |

Có thể lưu đoạn SQL điền ảnh ở cuối hướng dẫn thành `fill_step_images_from_cover.sql` nếu cần chạy lại. `review.csv`, `review_with_steps.csv`, `viet_recipes.py`, `fill_recipe_steps.py`, `fill_recipe_details.py` và thư mục `recipe_csv` chỉ cần giữ nếu muốn tái tạo hoặc chỉnh sửa dữ liệu nguồn. Quy trình nhập trực tiếp bên dưới dùng `review_filled.csv`.

## 1. Chuẩn bị database

Nếu `CookingAppDB` đang dùng schema cũ có bảng `Recipe_Nutrition`, chạy `migrate_recipe_calories.sql` trước khi cập nhật backend. Script giữ lại bảng cũ và các giá trị đã có trong `Recipes.calories`. Sau đó chạy `seed_users_community.sql` nếu chưa có tài khoản mẫu từ script này.

Nếu `CookingAppDB` đã dùng schema mới và đã chạy seed người dùng, chuyển sang bước 2.

Nếu dựng trên máy mới, mở SSMS và chạy lần lượt:

1. `cooking_app_schema.sql`
2. `seed_users_community.sql`

Script nhập món đọc 10 tài khoản mẫu từ `Users` để gán `author_id`.

## 2. Nạp dữ liệu món ăn

Cài Python và Microsoft ODBC Driver 18 for SQL Server. Trong PowerShell, chạy:

```powershell
cd F:\CookingApp\database
python -m pip install pyodbc
python import_recipes_sqlserver.py --server localhost --csv review_filled.csv
```

Lệnh dùng Windows Authentication và kết nối vào `CookingAppDB`. Nếu SQL Server chạy trên máy hoặc instance khác, thay `localhost` bằng tên kết nối trong SSMS.

Script chỉ ghi vào `Categories`, `Ingredients`, `Recipes`, `Recipe_Categories`, `Recipe_Steps` và `Recipe_Ingredients`. Danh mục đã có được dùng lại theo `slug`, nguyên liệu theo tên. Món có tên đã tồn tại sẽ được bỏ qua. Vì vậy, chạy lại importer có thể thêm món mới, nhưng **việc sửa một công thức trong CSV rồi chạy lại sẽ không cập nhật món đã nhập**.

Mặc định, món mới có trạng thái `DRAFT` và `PRIVATE`. Nếu muốn món mới hiện ngay trên **app thử nghiệm**, thêm `--publish-test` khi nhập lần đầu:

```powershell
python import_recipes_sqlserver.py --server localhost --csv review_filled.csv --publish-test
```

Cờ này áp dụng cho món mới trong lần chạy đó. Với món đã nhập, cần cập nhật trạng thái trên đúng những món muốn công khai.

## 3. Điền ảnh bìa cho bước chưa có ảnh

Sau khi nhập món, chạy đoạn SQL sau trong SSMS. Nếu một bước đang trống ảnh và công thức có ảnh bìa, bước đó sẽ dùng ảnh bìa của công thức.

```sql
USE CookingAppDB;
GO

UPDATE s
SET s.image_url = LTRIM(RTRIM(r.image_url))
FROM dbo.Recipe_Steps AS s
JOIN dbo.Recipes AS r ON r.recipe_id = s.recipe_id
WHERE NULLIF(LTRIM(RTRIM(s.image_url)), '') IS NULL
  AND NULLIF(LTRIM(RTRIM(r.image_url)), '') IS NOT NULL;

SELECT @@ROWCOUNT AS steps_updated;
```

## 4. Kiểm tra kết quả

PowerShell hiển thị số món đã nhập và lý do bỏ qua. `Mục nguyên liệu bị bỏ qua` là số **mục nguyên liệu**, nên một món vẫn có thể được nhập với danh sách nguyên liệu chưa đầy đủ.

Kiểm tra số món theo danh mục và trạng thái trong SSMS:

```sql
USE CookingAppDB;

SELECT
    c.name AS category_name,
    COUNT(*) AS total_recipes,
    SUM(CASE
        WHEN r.status = 'PUBLISHED' AND r.visibility = 'PUBLIC' THEN 1
        ELSE 0
    END) AS public_recipes
FROM dbo.Categories AS c
JOIN dbo.Recipe_Categories AS rc ON rc.category_id = c.category_id
JOIN dbo.Recipes AS r ON r.recipe_id = rc.recipe_id
GROUP BY c.name
ORDER BY c.name;
```

Nếu mục tiêu chỉ là nạp món ăn, quy trình kết thúc ở đây. Nếu sau này cần thêm dữ liệu yêu thích, lịch sử nấu, đánh giá và đi chợ cho món công khai, chạy lại `seed_users_community.sql` sau khi các món thử nghiệm đã ở trạng thái `PUBLISHED` và `PUBLIC`.
