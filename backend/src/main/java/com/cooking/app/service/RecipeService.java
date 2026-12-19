package com.cooking.app.service;

import com.cooking.app.dto.CookingDtos.*;
import com.cooking.app.repository.CookingRepository;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RecipeService {
    private static final String CARD = """
        SELECT r.recipe_id AS id, r.title, r.image_url AS imageUrl, r.cook_time_mins AS cookMinutes,
        r.difficulty, r.is_featured AS featured, CAST(CASE WHEN f.favorite_id IS NULL THEN 0 ELSE 1 END AS bit) AS favorite,
        f.recipe_id AS copyId, COALESCE(h.timesCooked, 0) AS timesCooked,
        stats.rating AS rating, stats.reviewCount AS reviewCount
        FROM Recipes r
        OUTER APPLY (SELECT TOP (1) f.favorite_id, f.recipe_id FROM User_Favorites f
            JOIN Recipes saved ON saved.recipe_id=f.recipe_id WHERE f.user_id=?
            AND (f.recipe_id=r.recipe_id OR (saved.parent_recipe_id=r.recipe_id AND saved.author_id=f.user_id))
            ORDER BY f.favorite_id) f
        OUTER APPLY (SELECT COUNT(*) AS timesCooked, MAX(cooked_at) AS lastCooked
            FROM User_Cooked_History WHERE user_id=? AND recipe_id=r.recipe_id) h
        OUTER APPLY (SELECT AVG(CAST(rating AS float)) AS rating, COUNT(*) AS reviewCount
            FROM Recipe_Reviews WHERE recipe_id=COALESCE(r.parent_recipe_id,r.recipe_id)) stats
        """;
    private static final String PUBLIC = "r.visibility='PUBLIC' AND r.status='PUBLISHED' AND r.parent_recipe_id IS NULL";
    private final CookingRepository db;

    public RecipeService(CookingRepository db) {
        this.db = db;
    }

    public List<Map<String, Object>> categories() {
        return db.rows("SELECT category_id AS id, name, slug FROM Categories ORDER BY display_order, category_id");
    }

    public List<Map<String, Object>> ingredients() {
        return db.rows("SELECT ingredient_id AS id, name, default_unit AS unit FROM Ingredients ORDER BY name");
    }

    public RecipeSuggestions suggestions(RecipeQuestion question) {
        return suggestions(question, List.of(), List.of(), null);
    }

    RecipeSuggestions suggestions(RecipeQuestion question, List<String> additions, List<String> removals, Integer maxMinutes) {
        Map<String, String> catalog = new LinkedHashMap<>();
        Map<Integer, String> namesById = new LinkedHashMap<>();
        for (Map<String, Object> ingredient : ingredients()) {
            String name = (String) ingredient.get("name");
            String folded = RecipeChat.ingredientWords(name);
            if (folded.isEmpty()) continue;
            catalog.putIfAbsent(folded, name);
            namesById.put(((Number) ingredient.get("id")).intValue(), folded);
        }
        RecipeChat.addCommonIngredients(catalog);
        String normalized = RecipeChat.words(question.message());
        var editedFilters = question.filters();
        boolean filterWithShortage = RecipeChat.specifiesTimeFilter(normalized) && RecipeChatAdvice.isMissingFollowUp(normalized);
        if (editedFilters == null && !filterWithShortage && additions.isEmpty() && removals.isEmpty() && maxMinutes == null) {
            var advice = RecipeChatAdvice.answer(db, question.message(), question.context(), catalog);
            if (advice != null) return advice;
        }

        var turn = editedFilters == null
            ? RecipeChat.applySearchUpdate(RecipeChat.parse(question.message(), question.context(), catalog),
                catalog, additions, removals, maxMinutes)
            : editedSearch(question, catalog, normalized);
        RecipeChatContext context = turn.context();
        List<String> recognized = context.ingredients() == null ? List.of()
            : context.ingredients().stream().map(catalog::get).filter(java.util.Objects::nonNull).toList();
        if (turn.reply() != null)
            return new RecipeSuggestions(recognized, context.maxMinutes(), List.of(), context, turn.reply(), null,
                editedFilters == null ? displayFilters(context, catalog) : editedFilters);

        Map<Integer, Integer> matches = new LinkedHashMap<>();
        for (int i = 0; i < context.ingredients().size(); i++) {
            int group = i + 1;
            String phrase = context.ingredients().get(i);
            namesById.forEach((id, name) -> {
                if (RecipeChat.matches(phrase, name)) matches.putIfAbsent(id, group);
            });
        }
        List<Integer> excluded = namesById.entrySet().stream()
            .filter(entry -> context.excluded().stream().anyMatch(phrase -> RecipeChat.matches(phrase, entry.getValue())))
            .map(Map.Entry::getKey).toList();
        List<Integer> preferred = context.preferred() == null ? List.of() : namesById.entrySet().stream()
            .filter(entry -> RecipeChat.matches(context.preferred(), entry.getValue())).map(Map.Entry::getKey).toList();

        var expiring = editedFilters == null ? List.<String>of()
            : filterNames(editedFilters.expiring(), catalog).values().stream().distinct()
                .filter(context.ingredients()::contains).toList();
        var priorityIds = namesById.entrySet().stream()
            .filter(entry -> expiring.stream().anyMatch(phrase -> RecipeChat.matches(phrase, entry.getValue())))
            .map(Map.Entry::getKey).toList();
        boolean urgent = editedFilters != null && editedFilters.expiring() != null && !editedFilters.expiring().isEmpty();
        if (urgent && priorityIds.isEmpty()) {
            return new RecipeSuggestions(recognized, context.maxMinutes(), List.of(), context,
                "Kho Bếp Nhà chưa tìm được nguyên liệu sắp hết hạn để gợi ý.", null, displayFilters(context, catalog));
        }

        String supplied = matches.entrySet().stream()
            .map(entry -> "{\"id\":" + entry.getKey() + ",\"group\":" + entry.getValue() + "}")
            .collect(java.util.stream.Collectors.joining(",", "[", "]"));
        List<Object> args = new ArrayList<>(List.of(supplied, excluded.toString(), context.seen().toString(), priorityIds.toString()));
        StringBuilder filters = new StringBuilder();
        if (context.preferred() != null) {
            filters.append("""
                 AND EXISTS (SELECT 1 FROM Recipe_Ingredients wanted
                     JOIN OPENJSON(?) WITH (ingredient_id int '$') liked ON liked.ingredient_id=wanted.ingredient_id
                     WHERE wanted.recipe_id=r.recipe_id)
                """);
            args.add(preferred.toString());
        }
        if (context.maxMinutes() != null) {
            filters.append(" AND r.cook_time_mins <= ?");
            args.add(context.maxMinutes());
        }
        if (context.category() != null) {
            filters.append("""
                 AND EXISTS (SELECT 1 FROM Recipe_Categories rc JOIN Categories c ON c.category_id=rc.category_id
                              WHERE rc.recipe_id=r.recipe_id AND c.slug=?)
                """);
            args.add(context.category());
        }
        if (context.easy()) {
            filters.append(" AND r.difficulty = ?");
            args.add("Dễ");
        }
        String sql = """
            WITH supplied AS (
                SELECT ingredient_id, ingredient_group FROM OPENJSON(?)
                WITH (ingredient_id int '$.id', ingredient_group int '$.group')
            ), excluded AS (
                SELECT ingredient_id FROM OPENJSON(?) WITH (ingredient_id int '$')
            ), seen AS (
                SELECT recipe_id FROM OPENJSON(?) WITH (recipe_id bigint '$')
            ), priority AS (
                SELECT ingredient_id FROM OPENJSON(?) WITH (ingredient_id int '$')
            ), ranked AS (
                SELECT TOP (3) r.recipe_id AS id, r.title, r.cook_time_mins AS cookMinutes,
                    COUNT(DISTINCT s.ingredient_group) AS matched,
                    COUNT(DISTINCT p.ingredient_id) AS urgentMatches,
                    COUNT(DISTINCT CASE WHEN s.ingredient_id IS NULL THEN ri.ingredient_id END) AS missing
                FROM Recipes r JOIN Recipe_Ingredients ri ON ri.recipe_id=r.recipe_id
                LEFT JOIN supplied s ON s.ingredient_id=ri.ingredient_id
                LEFT JOIN priority p ON p.ingredient_id=ri.ingredient_id
                WHERE %s %s
                  AND NOT EXISTS (SELECT 1 FROM seen WHERE recipe_id=r.recipe_id)
                  AND NOT EXISTS (SELECT 1 FROM Recipe_Ingredients blocked
                     JOIN excluded e ON e.ingredient_id=blocked.ingredient_id WHERE blocked.recipe_id=r.recipe_id)
                GROUP BY r.recipe_id, r.title, r.cook_time_mins
                %s
                ORDER BY urgentMatches DESC, %s matched DESC, %s, r.recipe_id DESC
            )
            SELECT r.id, r.title, r.cookMinutes, source.image_url AS imageUrl, i.name, s.ingredient_id AS supplied
            FROM ranked r JOIN Recipes source ON source.recipe_id=r.id
            JOIN Recipe_Ingredients ri ON ri.recipe_id=r.id
            JOIN Ingredients i ON i.ingredient_id=ri.ingredient_id
            LEFT JOIN supplied s ON s.ingredient_id=i.ingredient_id
            ORDER BY r.urgentMatches DESC, %s r.matched DESC, %s, r.id DESC, ri.recipe_ingredient_id
            """.formatted(PUBLIC, filters, urgent ? "HAVING COUNT(p.ingredient_id) > 0"
                    : recognized.isEmpty() || context.preferred() != null ? "" : "HAVING COUNT(s.ingredient_id) > 0",
                urgent ? "CASE WHEN COUNT(CASE WHEN s.ingredient_id IS NULL THEN 1 END)=0 THEN 0 ELSE 1 END," : "",
                context.quick() || matches.isEmpty() ? "cookMinutes, missing" : "missing, cookMinutes",
                urgent ? "CASE WHEN r.missing=0 THEN 0 ELSE 1 END," : "",
                context.quick() || matches.isEmpty() ? "r.cookMinutes, r.missing" : "r.missing, r.cookMinutes");
        Map<Long, RecipeSuggestion> suggestions = new LinkedHashMap<>();
        for (Map<String, Object> row : db.rows(sql, args.toArray())) {
            long id = ((Number) row.get("id")).longValue();
            RecipeSuggestion recipe = suggestions.computeIfAbsent(id, key -> new RecipeSuggestion(key,
                (String) row.get("title"), ((Number) row.get("cookMinutes")).intValue(), new ArrayList<>(), new ArrayList<>(),
                (String) row.get("imageUrl")));
            List<String> list = row.get("supplied") == null ? recipe.missing() : recipe.available();
            String name = (String) row.get("name");
            if (!list.contains(name)) list.add(name);
        }

        var seen = new java.util.LinkedHashSet<>(context.seen());
        seen.addAll(suggestions.keySet());
        var next = new RecipeChatContext(context.ingredients(), context.excluded(), context.maxMinutes(), context.category(),
            context.quick(), context.easy(), seen.stream().skip(Math.max(0, seen.size() - 30)).toList(),
            context.preferred(), suggestions.keySet().stream().toList(), null);
        String time = context.maxMinutes() == null ? "" : " trong tối đa " + context.maxMinutes() + " phút";
        String reply = suggestions.isEmpty()
            ? "Mình chưa tìm thấy món phù hợp" + time + "." + (context.easy()
                ? " Bạn có thể hỏi “mọi độ khó” để tìm thêm."
                : " Bạn có thể đổi nguyên liệu hoặc bắt đầu lại.")
            : context.preferred() != null
                ? "Mình tìm được " + suggestions.size() + " món với " + catalog.get(context.preferred()).toLowerCase(java.util.Locale.ROOT) + time + "."
            : "Mình tìm được " + suggestions.size() + " món" + time
                + (recognized.isEmpty() ? "." : " phù hợp với " + String.join(", ", recognized) + ".");
        if (!recognized.isEmpty() && !suggestions.isEmpty()
                && suggestions.values().stream().allMatch(recipe -> !recipe.missing().isEmpty())) {
            reply = "Các món dưới đây dùng được một phần nguyên liệu bạn có, nhưng món nào cũng cần thêm nguyên liệu.";
        }
        if (urgent) {
            reply = suggestions.isEmpty() ? "Chưa có món phù hợp dùng đồ sắp hết hạn với điều kiện này."
                : "Ưu tiên dùng " + expiring.stream().map(catalog::get).collect(java.util.stream.Collectors.joining(", "))
                    + ". " + reply;
        }
        return new RecipeSuggestions(recognized, context.maxMinutes(), List.copyOf(suggestions.values()), next, reply, null,
            displayFilters(next, catalog));
    }

    private static RecipeChat.Turn editedSearch(RecipeQuestion question, Map<String, String> catalog, String normalized) {
        var filters = question.filters();
        var available = filterNames(filters.available(), catalog);
        var excluded = filterNames(filters.excluded(), catalog);
        var prior = filters.fromFridge() ? null : question.context();
        Integer minutes = filters.fromFridge() ? RecipeChat.timeLimit(normalized) : null;
        if (minutes == null && filters.maxMinutes() != null) {
            minutes = Input.between(filters.maxMinutes(), 0, 1440, "Thời gian nấu");
        }
        var excludedKeys = excluded.values().stream().distinct().toList();
        var availableKeys = available.values().stream().distinct().filter(key -> !excludedKeys.contains(key)).toList();
        String category = prior == null ? null : prior.category();
        var context = new RecipeChatContext(availableKeys, excludedKeys, minutes, category,
            prior != null && prior.quick(), prior != null && prior.easy(), List.of(), null, List.of(), null);
        String reply = null;
        var unknown = new ArrayList<String>();
        if (filters.available() != null) filters.available().stream().filter(name -> !available.containsKey(name)).forEach(unknown::add);
        if (filters.excluded() != null) filters.excluded().stream().filter(name -> !excluded.containsKey(name)).forEach(unknown::add);
        if (!unknown.isEmpty()) {
            reply = "Kho Bếp Nhà chưa nhận ra: " + String.join(", ", unknown) + ". Bạn có thể sửa tên hoặc bỏ nguyên liệu này.";
        } else if (filters.fromFridge() && availableKeys.isEmpty()) {
            reply = "Tủ lạnh chưa có nguyên liệu phù hợp để tìm món.";
        }
        return new RecipeChat.Turn(context, reply);
    }

    private static Map<String, String> filterNames(List<String> names, Map<String, String> catalog) {
        Map<String, String> result = new LinkedHashMap<>();
        if (names == null) return result;
        if (names.size() > 12) throw ApiException.bad("Mỗi danh sách hỗ trợ tối đa 12 nguyên liệu");
        for (String name : names) {
            String key = RecipeChat.catalogName(name, catalog);
            if (key != null) result.put(name, key);
        }
        return result;
    }

    private static RecipeSearchFilters displayFilters(RecipeChatContext context, Map<String, String> catalog) {
        List<String> available = context.ingredients() == null ? List.of()
            : context.ingredients().stream().filter(java.util.Objects::nonNull).map(key -> catalog.getOrDefault(key, key)).toList();
        List<String> excluded = context.excluded() == null ? List.of()
            : context.excluded().stream().filter(java.util.Objects::nonNull).map(key -> catalog.getOrDefault(key, key)).toList();
        return new RecipeSearchFilters(available, excluded, context.maxMinutes(), false);
    }

    Map<String, Object> chatRecipe(Long id, String title) {
        if (id == null && (title == null || title.isBlank())) return Map.of();
        String match = id != null ? "r.recipe_id=?" : "CHARINDEX(?, r.title COLLATE Latin1_General_100_CI_AI)>0";
        return db.rows("""
            SELECT TOP (1) r.recipe_id AS id, r.title, r.cook_time_mins AS cookMinutes, r.default_servings AS servings,
                (SELECT TOP (30) i.name, ri.quantity, ri.unit, LEFT(ri.note, 300) AS note
                 FROM Recipe_Ingredients ri JOIN Ingredients i ON i.ingredient_id=ri.ingredient_id
                 WHERE ri.recipe_id=r.recipe_id ORDER BY ri.recipe_ingredient_id FOR JSON PATH) AS ingredients,
                (SELECT TOP (20) step_number AS number, step_title AS title, LEFT(instruction, 1200) AS instruction,
                    LEFT(tip_text, 400) AS tip, timer_seconds AS timerSeconds
                 FROM Recipe_Steps WHERE recipe_id=r.recipe_id ORDER BY step_number FOR JSON PATH) AS steps
            FROM Recipes r WHERE %s AND %s ORDER BY LEN(r.title), r.recipe_id
            """.formatted(PUBLIC, match), id != null ? id : title).stream().findFirst().orElseGet(Map::of);
    }

    public List<Map<String, Object>> list(long user, String scope, String query, Integer category, String difficulty,
                                          Integer min, Integer max, String sort, int page) {
        String predicate = switch (scope) {
            case "catalog" -> PUBLIC;
            case "favorites" -> "r.author_id=? AND r.parent_recipe_id IS NOT NULL AND f.recipe_id=r.recipe_id";
            case "cooked" -> """
                h.timesCooked>0 AND (r.author_id=? OR (r.visibility='PUBLIC' AND r.status='PUBLISHED'))
                """;
            default -> throw ApiException.bad("Danh sách công thức không hợp lệ");
        };
        List<Object> args = new ArrayList<>(List.of(user, user));
        if (!"catalog".equals(scope)) args.add(user);
        StringBuilder sql = new StringBuilder(CARD).append(" WHERE ").append(predicate);
        String keyword = Input.optional(query, "Từ khóa", 120);
        if (keyword != null) {
            for (String word : keyword.split("\\s+")) {
                String match = "%" + word.replace("!", "!!").replace("%", "!%").replace("_", "!_")
                    .replace("[", "![") + "%";
                sql.append('\n').append("""
                    AND (r.title COLLATE Latin1_General_100_CI_AI LIKE ? ESCAPE '!' OR EXISTS (
                        SELECT 1 FROM Recipe_Ingredients ri JOIN Ingredients i ON i.ingredient_id=ri.ingredient_id
                        WHERE ri.recipe_id=r.recipe_id AND i.name COLLATE Latin1_General_100_CI_AI LIKE ? ESCAPE '!'))
                    """);
                args.add(match);
                args.add(match);
            }
        }
        if (category != null) {
            sql.append(" AND EXISTS (SELECT 1 FROM Recipe_Categories WHERE recipe_id=r.recipe_id AND category_id=?)");
            args.add(category);
        }
        if (difficulty != null && !difficulty.isBlank()) {
            sql.append(" AND r.difficulty=?");
            args.add(difficulty(difficulty));
        }
        if (min != null) {
            sql.append(" AND r.cook_time_mins>=?");
            args.add(Input.between(min, 0, 1440, "Thời gian tối thiểu"));
        }
        if (max != null) {
            sql.append(" AND r.cook_time_mins<=?");
            args.add(Input.between(max, 0, 1440, "Thời gian tối đa"));
        }
        if (min != null && max != null && min > max) throw ApiException.bad("Khoảng thời gian không hợp lệ");
        if ("featured".equals(sort) && "catalog".equals(scope)) sql.append(" AND r.is_featured=1");
        String order = switch (sort) {
            case "popular" -> "stats.rating DESC, stats.reviewCount DESC, r.view_count DESC";
            case "recommended" -> """
                (SELECT COUNT(*) FROM User_Favorites fav JOIN Recipes copy ON copy.recipe_id=fav.recipe_id
                    WHERE copy.recipe_id=r.recipe_id OR copy.parent_recipe_id=r.recipe_id) DESC,
                stats.rating DESC, stats.reviewCount DESC
                """;
            case "fast" -> "r.cook_time_mins ASC";
            default -> "cooked".equals(scope) ? "h.lastCooked DESC" : "r.created_at DESC";
        };
        sql.append(" ORDER BY ").append(order).append(", r.recipe_id DESC OFFSET ? ROWS FETCH NEXT 24 ROWS ONLY");
        args.add(Input.between(page, 0, 10000, "Trang") * 24);
        return db.rows(sql.toString(), args.toArray());
    }

    public Map<String, Object> readable(long user, long recipe) {
        return db.one("""
            SELECT recipe_id AS id, author_id AS authorId, parent_recipe_id AS parentId,
                default_servings AS servings, title, image_url AS imageUrl, calories
            FROM Recipes r WHERE recipe_id=? AND (author_id=? OR (
            visibility='PUBLIC' AND status='PUBLISHED' AND parent_recipe_id IS NULL))
            """, recipe, user);
    }

    public Map<String, Object> detail(long user, long recipe) {
        Map<String, Object> access = readable(user, recipe);
        Map<String, Object> detail = new LinkedHashMap<>(db.one(CARD + " WHERE r.recipe_id=?", user, user, recipe));
        detail.putAll(db.one("""
            SELECT r.description, r.default_servings AS servings, r.parent_recipe_id AS parentId, u.full_name AS author
            FROM Recipes r JOIN Users u ON u.user_id=r.author_id WHERE r.recipe_id=?
            """, recipe));
        detail.put("ingredients", db.rows("""
            SELECT i.ingredient_id AS ingredientId, i.name, ri.quantity, ri.unit, ri.note
            FROM Recipe_Ingredients ri JOIN Ingredients i ON i.ingredient_id=ri.ingredient_id
            WHERE ri.recipe_id=? ORDER BY ri.recipe_ingredient_id
            """, recipe));
        detail.put("steps", db.rows("""
            SELECT step_number AS number, step_title AS title, instruction, image_url AS imageUrl, tip_text AS tip,
                timer_seconds AS timerSeconds FROM Recipe_Steps WHERE recipe_id=? ORDER BY step_number
            """, recipe));
        Object calories = access.get("calories");
        detail.put("nutrition", calories == null ? null : Map.of("calories", calories));
        long original = access.get("parentId") == null ? recipe : ((Number) access.get("parentId")).longValue();
        detail.put("myReview", db.rows("""
            SELECT rating FROM Recipe_Reviews WHERE recipe_id=? AND user_id=?
            """, original, user).stream().findFirst().orElse(null));
        return detail;
    }

    @Transactional
    public Id favorite(long user, long recipe) {
        db.lockUser(user);
        Map<String, Object> access = readable(user, recipe);
        long original = access.get("parentId") == null ? recipe : ((Number) access.get("parentId")).longValue();
        List<Map<String, Object>> copies = db.rows("""
            SELECT TOP (1) recipe_id AS id FROM Recipes WHERE author_id=? AND parent_recipe_id=? ORDER BY recipe_id
            """, user, original);
        long copy = copies.isEmpty() ? copyRecipe(user, original) : ((Number) copies.getFirst().get("id")).longValue();
        db.update("""
            INSERT INTO User_Favorites(user_id, recipe_id)
            SELECT ?,? WHERE NOT EXISTS (SELECT 1 FROM User_Favorites WHERE user_id=? AND recipe_id=?)
            """, user, copy, user, copy);
        return new Id(copy);
    }

    @Transactional
    public void unfavorite(long user, long recipe) {
        db.lockUser(user);
        readable(user, recipe);
        db.update("""
            DELETE f FROM User_Favorites f JOIN Recipes r ON r.recipe_id=f.recipe_id
            WHERE f.user_id=? AND (r.recipe_id=? OR r.parent_recipe_id=?)
            """, user, recipe, recipe);
    }

    private long copyRecipe(long user, long original) {
        long copy = db.id("""
            INSERT INTO Recipes(author_id,title,description,image_url,cook_time_mins,default_servings,calories,
                parent_recipe_id,visibility,status,difficulty)
            OUTPUT inserted.recipe_id
            SELECT ?,title,description,image_url,cook_time_mins,default_servings,calories,recipe_id,'PRIVATE','PUBLISHED',difficulty
            FROM Recipes WHERE recipe_id=?
            """, user, original);
        db.update("""
            INSERT INTO Recipe_Categories(recipe_id,category_id)
            SELECT ?,category_id FROM Recipe_Categories WHERE recipe_id=?
            """, copy, original);
        db.update("""
            INSERT INTO Recipe_Ingredients(recipe_id,ingredient_id,quantity,unit,note)
            SELECT ?,ingredient_id,quantity,unit,note FROM Recipe_Ingredients WHERE recipe_id=?
            """, copy, original);
        db.update("""
            INSERT INTO Recipe_Steps(recipe_id,step_number,step_title,instruction,image_url,tip_text,timer_seconds)
            SELECT ?,step_number,step_title,instruction,image_url,tip_text,timer_seconds FROM Recipe_Steps WHERE recipe_id=?
            """, copy, original);
        return copy;
    }

    @Transactional
    public void edit(long user, long recipe, RecipeEdit input) {
        db.lockUser(user);
        db.one("""
            SELECT r.recipe_id FROM Recipes r JOIN User_Favorites f ON f.recipe_id=r.recipe_id
            WHERE r.recipe_id=? AND r.author_id=? AND f.user_id=? AND r.parent_recipe_id IS NOT NULL
            """, recipe, user, user);
        if (input.ingredients() == null || input.ingredients().isEmpty() || input.ingredients().size() > 100
            || input.steps() == null || input.steps().isEmpty() || input.steps().size() > 100)
            throw ApiException.bad("Công thức cần từ 1 đến 100 nguyên liệu và bước nấu");
        db.update("""
            UPDATE Recipes SET title=?, description=?, default_servings=?, cook_time_mins=?, difficulty=? WHERE recipe_id=?
            """, Input.text(input.title(), "tên món", 200), Input.optional(input.description(), "Mô tả", 4000),
            Input.between(input.servings(), 1, 99, "Khẩu phần"), Input.between(input.cookMinutes(), 1, 1440, "Thời gian nấu"),
            difficulty(input.difficulty()), recipe);
        db.update("DELETE FROM Recipe_Ingredients WHERE recipe_id=?", recipe);
        var used = new java.util.HashSet<Integer>();
        for (IngredientInput ingredient : input.ingredients()) {
            if (ingredient == null || ingredient.ingredientId() == null || !used.add(ingredient.ingredientId()))
                throw ApiException.bad("Mỗi nguyên liệu chỉ được thêm một lần");
            db.one("SELECT ingredient_id FROM Ingredients WHERE ingredient_id=?", ingredient.ingredientId());
            db.update("""
                INSERT INTO Recipe_Ingredients(recipe_id,ingredient_id,quantity,unit,note) VALUES (?,?,?,?,?)
                """, recipe, ingredient.ingredientId(), Input.quantity(ingredient.quantity()),
                Input.text(ingredient.unit(), "đơn vị", 30), Input.optional(ingredient.note(), "Ghi chú", 500));
        }
        db.update("DELETE FROM Recipe_Steps WHERE recipe_id=?", recipe);
        int index = 1;
        for (StepInput step : input.steps()) {
            if (step == null) throw ApiException.bad("Bước nấu không hợp lệ");
            db.update("""
                INSERT INTO Recipe_Steps(recipe_id,step_number,step_title,instruction,image_url,tip_text,timer_seconds)
                VALUES (?,?,?,?,?,?,?)
                """, recipe, index++, Input.optional(step.title(), "Tên bước", 200),
                Input.text(step.instruction(), "hướng dẫn", 4000), Input.httpsUrl(step.imageUrl(), "Ảnh bước nấu"),
                Input.optional(step.tip(), "Mẹo", 100), step.timerSeconds() == null ? null :
                    Input.between(step.timerSeconds(), 1, 86400, "Số giây hẹn giờ"));
        }
    }

    public Id complete(long user, long recipe) {
        readable(user, recipe);
        db.one("SELECT TOP (1) step_id FROM Recipe_Steps WHERE recipe_id=?", recipe);
        return new Id(db.id("""
            INSERT INTO User_Cooked_History(user_id,recipe_id) OUTPUT inserted.history_id VALUES (?,?)
            """, user, recipe));
    }

    @Transactional
    public void review(long user, long recipe, Review input) {
        db.lockUser(user);
        Map<String, Object> access = readable(user, recipe);
        long original = access.get("parentId") == null ? recipe : ((Number) access.get("parentId")).longValue();
        if (db.rows("""
            SELECT TOP (1) h.history_id FROM User_Cooked_History h JOIN Recipes r ON r.recipe_id=h.recipe_id
            WHERE h.user_id=? AND (r.recipe_id=? OR r.parent_recipe_id=?)
            """, user, original, original).isEmpty()) throw ApiException.bad("Bạn cần hoàn thành món trước khi đánh giá");
        int rating = Input.between(input.rating(), 1, 5, "Điểm đánh giá");
        if (db.update("UPDATE Recipe_Reviews SET rating=? WHERE recipe_id=? AND user_id=?",
            rating, original, user) == 0) {
            db.update("INSERT INTO Recipe_Reviews(recipe_id,user_id,rating) VALUES (?,?,?)",
                original, user, rating);
        }
    }

    private String difficulty(String value) {
        if (!List.of("Dễ", "Trung bình", "Khó").contains(value == null ? "" : value))
            throw ApiException.bad("Độ khó không hợp lệ");
        return value;
    }
}
