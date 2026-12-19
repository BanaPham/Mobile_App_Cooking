package com.cooking.app.service;

import com.cooking.app.dto.CookingDtos.RecipeChatContext;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

final class RecipeChat {
    private static final Pattern TIME = Pattern.compile("\\b(?:(duoi|chua den) )?([0-9]{1,4}) ?phut\\b");
    private static final Pattern AVAILABLE = Pattern.compile(
        "^(?:(?:toi|minh|nha|nha minh) )?(?:dang |chi )?(?:co|con) (?!the |mon |gi |cach |nen |can |neu )");
    private static final Pattern EXCLUSION = Pattern.compile(
        "\\b(?:khong (?:con|co|dung|an|cho|lay|thich)|het|thieu|bo qua|bo bot)\\s+");
    private static final Pattern CLAUSE = Pattern.compile(
        "[,;.!?]+|\\b(?:nhung|tuy nhien)\\b|\\b(?:ma|va) (?=(?:toi |minh )?(?:co|con|them|het|thieu|khong) )");
    private static final Pattern PREFERENCE = Pattern.compile("\\b(?<!khong )(?:thich|me|khoai|chuong|muon an|them mon) (?:an |mon )?");
    private static final Pattern INSTRUCTIONS = Pattern.compile(
        "\\b(?:moi do kho|khong can de(?: nua)?|(?:bo|khong) gioi han thoi gian|de nau|don gian|goi y|mon khac)\\b");
    private static final Set<String> QUESTION_WORDS = Set.of("minh", "toi", "ban", "co", "con", "voi", "va",
        "nau", "lam", "mon", "an", "gi", "nao", "thi", "nen", "nhanh", "trong", "phut", "cho", "nguoi", "hom",
        "nay", "them", "bo", "doi", "de", "chay", "canh", "khac", "khong", "chi", "duoi", "sang");
    private static final Map<String, String> CATEGORIES = Map.of(
        "mon chay", "mon-chay", "mon canh", "mon-canh", "mon sang", "mon-sang", "bua sang", "mon-sang",
        "mon chinh", "mon-chinh", "mon an vat", "mon-an-vat", "do uong", "do-uong", "trang mieng", "mon-trang-mieng");
    private static final Map<String, String> COMMON_INGREDIENTS = Map.of(
        "ga", "gà", "thit bo", "thịt bò", "thit heo", "thịt heo", "ca", "cá",
        "tom", "tôm", "muc", "mực", "trung", "trứng", "dau hu", "đậu hũ");
    private static final RecipeChatContext EMPTY = new RecipeChatContext(List.of(), List.of(), null, null, false, false,
        List.of(), null, List.of(), null);

    private RecipeChat() {}

    record Turn(RecipeChatContext context, String reply) {}

    static void addCommonIngredients(Map<String, String> catalog) {
        COMMON_INGREDIENTS.forEach(catalog::putIfAbsent);
        catalog.putIfAbsent("thit lon", "thịt heo");
        catalog.putIfAbsent("dau phu", "đậu hũ");
    }

    static RecipeChatContext withSelection(RecipeChatContext context, Long recipeId) {
        var prior = context == null ? EMPTY : context;
        return new RecipeChatContext(prior.ingredients(), prior.excluded(), prior.maxMinutes(), prior.category(),
            prior.quick(), prior.easy(), prior.seen(), prior.preferred(), prior.shown(), recipeId);
    }

    static Turn parse(String message, RecipeChatContext previous, Map<String, String> catalog) {
        String raw = Input.text(message, "câu hỏi", 250);
        String expanded = Normalizer.normalize(raw, Normalizer.Form.NFC)
            .replaceAll("(?iU)(?<!thịt )(?<!bắp )(?<!sườn )(?<!thăn )(?<!gân )(?<!nạm )\\bbò\\b", "thịt bò");
        String question = words(expanded);
        String padded = " " + question + " ";
        RecipeChatContext prior = previous == null ? EMPTY : previous;
        if (Set.of("bat dau lai", "doi chu de", "xoa cuoc tro chuyen").contains(question))
            return new Turn(EMPTY, "Mình đã bỏ các điều kiện cũ. Bạn đang có nguyên liệu gì?");
        if (Set.of("cam on", "cam on ban", "thanks", "ok cam on").contains(question))
            return new Turn(prior, "Không có gì! Bạn có thể hỏi tiếp về món nhanh hơn hoặc thêm nguyên liệu.");
        if (Set.of("chao", "xin chao", "hello", "hi", "chao bep nha").contains(question))
            return new Turn(prior, "Chào bạn! Bạn đang có gì trong bếp, hay đang thèm món nào?");

        var preference = PREFERENCE.matcher(question);
        String preferred = validNames(prior.preferred() == null ? List.of() : List.of(prior.preferred()), catalog)
            .stream().findFirst().orElse(null);
        String newPreference = null;
        if (preference.find()) {
            String preferenceText = question.substring(preference.end());
            if (preferenceText.equals("bo") || preferenceText.startsWith("bo ")) {
                if (!raw.toLowerCase(Locale.ROOT).contains("bơ")) preferenceText = "thit " + preferenceText;
            }
            newPreference = ingredients(preferenceText, catalog).stream().findFirst().orElse(null);
            if (newPreference == null && !CATEGORIES.keySet().stream().anyMatch(kind -> padded.contains(" " + kind + " ")))
                return new Turn(prior, "Bạn thích món gì hoặc nguyên liệu nào? Nếu đang nghĩ đến một món cụ thể, gửi tên món cho mình nhé.");
        }
        var included = new ArrayList<String>();
        var omitted = new LinkedHashSet<String>();
        for (String clause : CLAUSE.split(Normalizer.normalize(expanded.toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
            .replace('đ', 'd').replaceAll("\\p{M}+", ""))) {
            String part = words(clause);
            var exclusion = EXCLUSION.matcher(part);
            if (exclusion.find()) {
                omitted.addAll(ingredients(part.substring(exclusion.end()), catalog));
                included.add(part.substring(0, exclusion.start()));
            } else {
                included.add(part);
            }
        }
        String includedText = newPreference == null ? String.join(" ", included)
            : String.join(" ", included.stream().map(String::strip).filter(part -> AVAILABLE.matcher(part).find()).toList());
        String ingredientText = TIME.matcher(INSTRUCTIONS.matcher(includedText).replaceAll(" ")).replaceAll(" ");
        for (String categoryPhrase : CATEGORIES.keySet()) {
            ingredientText = ingredientText.replaceAll("\\b" + categoryPhrase + "\\b", " ");
        }
        List<String> mentioned = ingredients(ingredientText.strip().replaceAll(" +", " "), catalog);
        if (newPreference == null && prior.preferred() != null && padded.contains(" thi sao ")
            && !AVAILABLE.matcher(question).find() && omitted.isEmpty()) {
            newPreference = mentioned.stream().findFirst().orElse(null);
            if (newPreference != null) {
                mentioned = List.of();
            }
        }
        if (newPreference != null) preferred = newPreference;
        boolean add = padded.contains(" them ");
        boolean replace = !add && !mentioned.isEmpty();
        boolean other = padded.contains(" mon khac ") || padded.contains(" goi y khac ");
        boolean quicker = padded.contains(" nhanh ");
        boolean easier = padded.contains(" de nau ") || padded.contains(" mon de ") || padded.contains(" don gian ");
        boolean clearTime = clearsTime(question);
        boolean clearEasy = padded.contains(" khong can de ") || padded.contains(" moi do kho ");
        Integer newLimit = timeLimit(question);
        String category = CATEGORIES.entrySet().stream()
            .filter(entry -> padded.contains(" " + entry.getKey() + " "))
            .map(Map.Entry::getValue).sorted().findFirst().orElse(null);
        boolean suggestion = padded.contains(" goi y ") || padded.contains(" nau gi ")
            || padded.contains(" an gi ") || padded.contains(" mon nao ");
        if (mentioned.isEmpty() && omitted.isEmpty() && newPreference == null && newLimit == null && category == null && !clearTime && !clearEasy
            && !quicker && !easier && !other && !suggestion) {
            return new Turn(prior, "Bạn muốn tìm món gì? Bạn có thể nói “Tôi thích gà”, hỏi cách nấu món vừa gợi ý hoặc hỏi thay nguyên liệu.");
        }

        List<String> priorIngredients = replace || newPreference != null ? List.of() : validNames(prior.ingredients(), catalog);
        List<String> priorExcluded = replace ? List.of() : validNames(prior.excluded(), catalog);
        var available = new LinkedHashSet<>(priorIngredients);
        available.addAll(mentioned);
        var excluded = new LinkedHashSet<>(priorExcluded);
        excluded.removeAll(mentioned);
        excluded.addAll(omitted);
        available.removeAll(excluded);
        if (preferred != null) {
            String wanted = preferred;
            if (excluded.stream().anyMatch(name -> matches(name, wanted) || matches(wanted, name))) preferred = null;
        }
        Integer max = newLimit != null ? newLimit : replace || clearTime ? null : prior.maxMinutes();
        if (max != null) Input.between(max, 0, 1440, "Thời gian nấu");
        String kind = category != null ? category : replace ? null : prior.category();
        if (!CATEGORIES.containsValue(kind == null ? "" : kind)) kind = null;
        var context = new RecipeChatContext(available.stream().limit(12).toList(), excluded.stream().limit(12).toList(),
            max, kind, quicker || (!replace && prior.quick()), !clearEasy && (easier || (!replace && prior.easy())),
            other && prior.seen() != null ? prior.seen().stream().filter(id -> id != null && id > 0).distinct().limit(30).toList() : List.of(),
            preferred, List.of(), null);
        return new Turn(context, null);
    }

    static boolean expressesPreference(String message) {
        return PREFERENCE.matcher(words(message)).find();
    }

    static boolean specifiesTimeFilter(String question) {
        return TIME.matcher(question).find() || clearsTime(question);
    }

    static Integer timeLimit(String question) {
        var time = TIME.matcher(question);
        if (!time.find()) return null;
        int minutes = Input.between(Integer.parseInt(time.group(2)), 1, 1440, "Thời gian nấu");
        return time.group(1) == null ? minutes : minutes - 1;
    }

    static String catalogName(String value, Map<String, String> catalog) {
        String key = ingredientWords(Input.text(value, "tên nguyên liệu", 80));
        return catalog.containsKey(key) ? canonical(key) : null;
    }

    static boolean specifiesSearch(String question) {
        return specifiesTimeFilter(question) || question.equals("mon khac") || question.equals("goi y mon khac")
            || AVAILABLE.matcher(question).find();
    }

    static Turn applySearchUpdate(Turn base, Map<String, String> catalog, List<String> additions,
                                  List<String> removals, Integer maxMinutes) {
        var context = base.context();
        var added = additions.stream().flatMap(name -> ingredients(ingredientWords(name), catalog).stream()).toList();
        var removed = removals.stream().flatMap(name -> ingredients(ingredientWords(name), catalog).stream()).toList();
        if (added.isEmpty() && removed.isEmpty() && maxMinutes == null) return base;
        var available = new LinkedHashSet<>(validNames(context.ingredients(), catalog));
        var excluded = new LinkedHashSet<>(validNames(context.excluded(), catalog));
        available.addAll(added);
        excluded.removeAll(added);
        excluded.addAll(removed);
        available.removeAll(excluded);
        String preferred = context.preferred();
        if (preferred != null && excluded.contains(preferred)) preferred = null;
        return new Turn(new RecipeChatContext(available.stream().limit(12).toList(), excluded.stream().limit(12).toList(),
            maxMinutes == null ? context.maxMinutes() : maxMinutes, context.category(), context.quick(), context.easy(),
            context.seen() == null ? List.of() : context.seen(), preferred, List.of(), null), null);
    }

    private static boolean clearsTime(String question) {
        return (" " + question + " ").contains(" bo gioi han thoi gian ")
            || (" " + question + " ").contains(" khong gioi han thoi gian ");
    }

    private static List<String> validNames(List<String> names, Map<String, String> catalog) {
        if (names == null) return List.of();
        return names.stream().limit(12).filter(name -> name != null && name.length() <= 250)
            .map(RecipeChat::words).filter(catalog::containsKey)
            .map(RecipeChat::canonical).distinct().toList();
    }

    static List<String> ingredients(String text, Map<String, String> catalog) {
        String[] tokens = text.split(" ");
        int longest = catalog.keySet().stream().mapToInt(name -> name.split(" ").length).max().orElse(1);
        var found = new LinkedHashSet<String>();
        for (int start = 0; start < tokens.length && found.size() < 12;) {
            int end = Math.min(start + longest, tokens.length);
            while (end > start) {
                String phrase = String.join(" ", Arrays.copyOfRange(tokens, start, end));
                if (catalog.containsKey(phrase) && !QUESTION_WORDS.contains(phrase)) {
                    found.add(canonical(phrase));
                    break;
                }
                end--;
            }
            start = Math.max(start + 1, end);
        }
        return new ArrayList<>(found);
    }

    static boolean matches(String phrase, String name) {
        if (phrase.equals("ga"))
            return name.equals("ga") || name.startsWith("ga ") || name.equals("thit ga") || name.startsWith("thit ga ")
                || name.startsWith("uc ga") || name.startsWith("dui ga") || name.startsWith("canh ga");
        if (phrase.equals("trung"))
            return name.equals("trung") || name.startsWith("trung ga") || name.equals("trung vit");
        if (phrase.equals("thit bo"))
            return name.startsWith("thit bo ") || name.equals("thit bo")
                || name.startsWith("bap bo") || name.startsWith("gan bo") || name.startsWith("gau bo")
                || name.startsWith("suon bo") || name.startsWith("nam bo")
                || name.startsWith("than bo") || name.startsWith("thit bap bo") || name.startsWith("suon sun bo");
        if (phrase.equals("dau hu"))
            return name.equals("dau phu") || name.startsWith("dau phu ") || name.equals("dau hu") || name.startsWith("dau hu ");
        return name.equals(phrase) || name.startsWith(phrase + " ");
    }

    private static String canonical(String name) {
        return switch (name) {
            case "thit lon" -> "thit heo";
            case "dau phu" -> "dau hu";
            default -> name;
        };
    }

    static String words(String text) {
        return Normalizer.normalize(text.toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
            .replace('đ', 'd').replaceAll("\\p{M}+", "").replaceAll("[^a-z0-9]+", " ").strip();
    }

    static String ingredientWords(String text) {
        return words(Normalizer.normalize(text, Normalizer.Form.NFC)
            .replaceFirst("(?iU)^bò\\b", "thịt bò"));
    }
}
