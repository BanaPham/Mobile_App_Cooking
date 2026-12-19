package com.cooking.app.service;

import com.cooking.app.dto.CookingDtos.RecipeChatContext;
import com.cooking.app.dto.CookingDtos.RecipeSuggestions;
import com.cooking.app.repository.CookingRepository;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

final class RecipeChatAdvice {
    private static final Pattern SWAP = Pattern.compile(
        "\\b(?:thay the|thay .{0,100}? bang|thay bang|(?:dung|co) gi thay|doi .{0,100}? sang|"
            + "thieu .{1,80}? (?:thi sao|lam sao))\\b");
    private static final Pattern MISSING_FOLLOW_UP = Pattern.compile(
        "\\b(?:khong (?:con|co)|het|thieu) .{1,100}? (?:thi|thit) (?:sao|lam sao|dung gi|thay .+)$");
    private static final Pattern SWAP_INGREDIENT = Pattern.compile("\\b(?:thieu|het|khong (?:con|co)|thay the|thay|doi) (.+)");
    private static final Pattern HOW_TO = Pattern.compile(
        "\\b(?:cach (?:nau|lam|che bien)|huong dan|nau(?: .{0,70}?)? (?:the nao|nhu nao|nhu the nao|sao)|"
            + "lam(?: .{0,70}?)? (?:the nao|nhu nao|nhu the nao|sao)|buoc [0-9]{1,3})\\b");
    private static final Pattern COOK_NUMBERED_RECIPE = Pattern.compile(
        "(?:^| )nau mon (?:thu )?(?:dau|nhat|mot|hai|ba|[0-9]{1,2})(?: |$)");
    private static final Pattern RECIPE_NUMBER = Pattern.compile("\\bmon (?:thu )?(dau|nhat|mot|hai|ba|[0-9]{1,2})\\b");
    private static final Pattern STEP_NUMBER = Pattern.compile("\\bbuoc ([0-9]{1,3})\\b");
    private static final Map<String, String> SWAPS = Map.of(
        "canh ga", "Dùng đùi gà chặt miếng cho món chiên, nướng hoặc kho. Miếng đùi dày hơn cánh, nên cần thêm thời gian để chín tới.",
        "hanh tim", "Dùng một ít hành tây băm khi phi hoặc xào. Hành tây vị nhẹ hơn, nên bạn nêm lại theo khẩu vị.",
        "hanh tay", "Với món xào hoặc súp, bạn có thể dùng hành tím băm. Nếu hành tây là nguyên liệu chính của món, kết cấu sẽ khác.",
        "hanh la", "Hẹ cắt nhỏ có thể thay hành lá để rắc lên món. Cho vào gần lúc tắt bếp để giữ mùi.",
        "ngo ri", "Nếu dùng để rắc lên món, bạn có thể thay bằng hành lá hoặc bỏ qua. Vị sẽ khác một chút.",
        "chanh", "Bạn có thể thử nước cốt chanh vàng khi cần vị chua. Thêm từng ít một rồi nếm lại.",
        "ca chua", "Nếu cà chua chỉ dùng để tạo sốt, thử cà chua hộp không nêm sẵn. Nếu món cần lát cà chua tươi, kết cấu sẽ khác.",
        "thit bo", "Bạn có thể thay thịt bò bằng thịt heo nạc thái mỏng hoặc thịt gà. Với món canh, nấu thịt chín trước khi cho rau vào.",
        "bo", "Nếu chỉ dùng bơ để xào hoặc áp chảo, có thể dùng dầu ăn trung tính. Với bánh hoặc kem, cần công thức phù hợp với loại chất béo thay thế.",
        "nuoc mam", "Trong món kho hoặc xào, có thể thử một ít nước tương rồi nếm lại. Hương vị và độ mặn sẽ khác.");

    private RecipeChatAdvice() {}

    static RecipeSuggestions answer(CookingRepository db, String message, RecipeChatContext context,
                                    Map<String, String> catalog) {
        String question = RecipeChat.words(message);
        boolean substitution = isSubstitutionQuestion(question);
        if (!substitution && !asksForDirections(question)) return null;

        List<Long> shown = context == null || context.shown() == null ? List.of()
            : context.shown().stream().filter(id -> id != null && id > 0).distinct().limit(3).toList();
        List<Map<String, Object>> recent = shown.isEmpty() ? List.of() : db.rows("""
            SELECT r.recipe_id AS id, r.title
            FROM Recipes r JOIN OPENJSON(?) WITH (id bigint '$') recent ON recent.id=r.recipe_id
            WHERE r.visibility='PUBLIC' AND r.status='PUBLISHED' AND r.parent_recipe_id IS NULL
            """, shown.toString());
        Map<String, Object> recipe = chooseRecipe(question, context, shown, recent);
        Long recipeId = recipe == null ? null : ((Number) recipe.get("id")).longValue();
        String title = recipe == null ? null : (String) recipe.get("title");
        String reply;
        if (substitution) {
            var target = SWAP_INGREDIENT.matcher(swapWords(message));
            String ingredientText = target.find() ? target.group(1) : question;
            // “Bơ” also folds to the conversational verb “bỏ”; a swap target is an ingredient.
            String ingredient = ingredientText.startsWith("bo ") || ingredientText.equals("bo") ? "bo"
                : RecipeChat.ingredients(ingredientText, catalog).stream().findFirst().orElse(null);
            if (ingredient == null) {
                reply = "Bạn thiếu nguyên liệu nào? Ví dụ: “Thiếu hành tím thì thay bằng gì?”.";
            } else {
                String swap = SWAPS.get(ingredient);
                if (swap == null) {
                    reply = "Mình chưa có phương án thay " + catalog.get(ingredient)
                        + " đã kiểm tra. Bạn cho mình biết nguyên liệu đang có, mình có thể tìm món khác phù hợp hơn.";
                } else {
                    String label = ingredient.equals("bo") ? "bơ" : catalog.get(ingredient);
                    reply = "Với " + label + ", " + Character.toLowerCase(swap.charAt(0)) + swap.substring(1);
                    if (recipeId != null && usesIngredient(db, recipeId, ingredient))
                        reply = "Nếu bạn đang nấu " + title + ":\n" + reply;
                }
            }
        } else if (recipeId == null) {
            reply = "Bạn muốn xem cách nấu món nào? Hãy tìm món trước, rồi hỏi theo tên hoặc nhắn “Món thứ 2 nấu thế nào?”.";
        } else {
            Integer step = requestedStep(question);
            List<Map<String, Object>> steps = db.rows("""
                SELECT TOP (4) step_number AS number, step_title AS title, instruction
                FROM Recipe_Steps WHERE recipe_id=? AND step_number=COALESCE(CAST(? AS int), step_number)
                ORDER BY step_number
                """, recipeId, step);
            reply = formatDirections(title, step, steps);
        }
        return new RecipeSuggestions(List.of(), null, List.of(), RecipeChat.withSelection(context, recipeId), reply, recipeId);
    }

    private static Map<String, Object> chooseRecipe(String question, RecipeChatContext context, List<Long> shown,
                                                     List<Map<String, Object>> recent) {
        if (shown.isEmpty()) return null;
        String padded = " " + question + " ";
        var named = recent.stream().filter(row -> padded.contains(" " + RecipeChat.words((String) row.get("title")) + " "))
            .max(java.util.Comparator.comparingInt(row -> ((String) row.get("title")).length()));
        if (named.isPresent()) return named.get();
        Integer position = recipePosition(question);
        Long selected = context == null ? null : context.selectedRecipe();
        Long target = selected != null && shown.contains(selected) ? selected : shown.getFirst();
        if (position != null) {
            if (position < 1 || position > shown.size()) return null;
            target = shown.get(position - 1);
        }
        Long wanted = target;
        return recent.stream().filter(row -> ((Number) row.get("id")).longValue() == wanted.longValue())
            .findFirst().orElse(null);
    }

    static Integer recipePosition(String question) {
        var numbered = RECIPE_NUMBER.matcher(question);
        if (!numbered.find()) return null;
        return switch (numbered.group(1)) {
            case "dau", "nhat", "mot" -> 1;
            case "hai" -> 2;
            case "ba" -> 3;
            default -> Integer.parseInt(numbered.group(1));
        };
    }

    static boolean isSubstitutionQuestion(String question) {
        return SWAP.matcher(question).find() || isMissingFollowUp(question);
    }

    static boolean isMissingFollowUp(String question) {
        return MISSING_FOLLOW_UP.matcher(question).find();
    }

    static boolean hasKnownMissingIngredient(String question) {
        var missing = SWAP_INGREDIENT.matcher(question);
        if (!missing.find()) return false;
        String ingredient = missing.group(1);
        return SWAPS.keySet().stream().anyMatch(name -> !name.equals("bo") && ingredient.startsWith(name + " "));
    }

    static String knownSubstitution(String message) {
        var target = SWAP_INGREDIENT.matcher(swapWords(message));
        if (!target.find()) return "";
        String ingredient = target.group(1);
        return SWAPS.entrySet().stream()
            .filter(entry -> !entry.getKey().equals("bo"))
            .filter(entry -> ingredient.equals(entry.getKey()) || ingredient.startsWith(entry.getKey() + " "))
            .max(java.util.Comparator.comparingInt(entry -> entry.getKey().length()))
            .map(Map.Entry::getValue).orElse("");
    }

    private static String swapWords(String message) {
        return RecipeChat.words(message.replaceAll("(?iuU)(?<!thịt )\\bbò\\b", "thịt bò"));
    }

    static boolean asksForDirections(String question) {
        return HOW_TO.matcher(question).find() || COOK_NUMBERED_RECIPE.matcher(question).find();
    }

    static Integer requestedStep(String question) {
        var step = STEP_NUMBER.matcher(question);
        return step.find() ? Integer.valueOf(step.group(1)) : null;
    }

    static String formatDirections(String title, Integer step, List<Map<String, Object>> steps) {
        if (steps.isEmpty()) {
            return step == null ? "Công thức " + title + " chưa có hướng dẫn từng bước."
                : "Mình không thấy bước " + step + " trong công thức " + title + ".";
        }
        var instructions = new StringBuilder(step == null ? "Cách nấu " + title + ":" : title + " — bước " + step + ":");
        for (var row : steps) {
            String instruction = ((String) row.get("instruction")).strip();
            if (instruction.length() > 450) instruction = instruction.substring(0, 450).stripTrailing() + "…";
            instructions.append("\n\n").append(row.get("number")).append(". ");
            if (row.get("title") instanceof String heading && !heading.isBlank())
                instructions.append(heading.strip()).append(" — ");
            instructions.append(instruction);
        }
        return instructions.toString();
    }

    private static boolean usesIngredient(CookingRepository db, long recipe, String ingredient) {
        return db.rows("""
            SELECT i.name FROM Recipe_Ingredients ri JOIN Ingredients i ON i.ingredient_id=ri.ingredient_id
            WHERE ri.recipe_id=?
            """, recipe).stream().anyMatch(row -> RecipeChat.matches(ingredient, RecipeChat.words((String) row.get("name"))));
    }
}
