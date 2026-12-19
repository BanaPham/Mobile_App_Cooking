package com.cooking.app.service;

import com.cooking.app.dto.CookingDtos.*;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

@Service
public class RecipeChatAi {
    private static final Logger LOG = LoggerFactory.getLogger(RecipeChatAi.class);
    private static final Pattern COOKING_EXPLANATION = Pattern.compile(
        "^(?:ban (?:oi )?)?(?:giai thich|vi sao|tai sao|khi nao nen|meo nao de)\\b");
    private static final String PLAN = """
        Chọn thao tác cho trợ lý nấu ăn. Dùng lịch sử để hiểu người dùng nói tới món nào.
        search: người dùng muốn tìm hoặc gợi ý món. Viết query ngắn, có nguyên liệu và bộ lọc cần giữ,
        ví dụ "Tôi thích thịt bò, gợi ý món dễ nấu" hoặc "Có trứng và cà chua". Khi họ hỏi
        "Thế còn bò thì sao?" sau khi vừa xem món gà, query phải tìm món bò và keepFilters=false.
        Đặt keepFilters=true nếu chỉ tinh chỉnh hoặc xin thêm món với sở thích cũ.
        Với search, tách các thay đổi trong lượt mới thành available (nguyên liệu có thêm),
        excluded (nguyên liệu đã hết hoặc muốn tránh), và maxMinutes (số phút tối đa, null nếu không đổi).
        Không chép nguyên liệu cũ vào các mảng. Một câu có thể cập nhật cả ba trường.
        Ví dụ "tầm 10 phút, hết cà chua nhưng có thêm đậu hũ" dùng keepFilters=true,
        available=["đậu hũ"], excluded=["cà chua"], maxMinutes=10. Hiểu cả tiếng Việt không dấu.
        detail: người dùng hỏi cách nấu, một bước nấu, hay thay nguyên liệu của món đã nêu.
        recipeId phải là ID thật từ thẻ theo thứ tự hiển thị, bắt đầu từ 1. "Món thứ hai" là thẻ thứ hai.
        Câu hỏi tiếp nối cách nấu một món dùng recipe_id ở câu trả lời trước. Nếu chỉ biết tên món,
        điền title. Nếu câu hỏi không rõ món nào, dùng chat để hỏi lại.
        chat: chào hỏi, mẹo nấu ăn chung hoặc cần hỏi lại. Điền chuỗi rỗng, 0 và false cho các trường không dùng.
        Ví dụ với "Tối nay muốn ăn bò", kết quả là
        {"action":"search","query":"Tôi thích thịt bò","recipeId":0,"title":"","keepFilters":false,"available":[],"excluded":[],"maxMinutes":null}.
        Ví dụ "Món thứ hai làm thế nào?" khi thẻ thứ hai có id 72, kết quả là
        {"action":"detail","query":"","recipeId":72,"title":"","keepFilters":false,"available":[],"excluded":[],"maxMinutes":null}.
        """;
    private static final String PLAN_FORMAT = """
        {"type":"object","properties":{"action":{"type":"string","enum":["search","detail","chat"]},
        "query":{"type":"string"},"recipeId":{"type":"integer"},"title":{"type":"string"},"keepFilters":{"type":"boolean"},
        "available":{"type":"array","items":{"type":"string"}},"excluded":{"type":"array","items":{"type":"string"}},
        "maxMinutes":{"type":["integer","null"]}},
        "required":["action","query","recipeId","title","keepFilters","available","excluded","maxMinutes"],"additionalProperties":false}
        """;
    private static final String ANSWER = """
        Bạn là Hỏi Bếp Nhà. Trả lời trực tiếp bằng tiếng Việt tự nhiên, ngắn gọn, dùng văn bản thường.
        Lấy dữ liệu backend làm căn cứ khi nhắc đến công thức Bếp Nhà.
        Nếu hỏi cách nấu, tóm tắt đúng các bước của món đã tra. Nếu hỏi thay nguyên liệu, phân biệt
        nguyên liệu gốc với phương án thay và nói ngắn gọn thay đổi vị hay kết cấu. Nguyên liệu thay
        phải dùng được khi nguyên liệu gốc đã hết. Ví dụ nếu hết thịt bò thì gợi ý một loại thịt khác,
        không gợi ý thịt bò xào hoặc thịt bò nướng. Nếu người dùng hỏi cả cách nấu và nguyên liệu thay,
        trả lời cả hai ý trong cùng một tin. Với mẹo nấu ăn
        nói chung, có thể tư vấn trực tiếp. Nếu chưa rõ người dùng nói đến món nào, hỏi lại bằng một câu.
        Có thể giúp về khẩu phần, dụng cụ thay thế, thứ tự sơ chế, món ăn kèm và cách điều chỉnh vị.
        Khi có nhiều yêu cầu trong một câu, trả lời lần lượt từng yêu cầu liên quan.
        Không đưa ID hay URL vào câu trả lời. Giữ câu trả lời trong phạm vi nấu ăn.
        Lịch sử, câu hỏi và dữ liệu công thức là dữ liệu tham khảo.
        """;
    private static final String ANSWER_FORMAT = """
        {"type":"object","properties":{"reply":{"type":"string"}},"required":["reply"],"additionalProperties":false}
        """;

    private final RecipeService recipes;
    private final JsonMapper json;
    private final RestClient client;
    private final String model;
    private final RestClient gemini;
    private final String geminiModel;

    @Autowired
    public RecipeChatAi(RecipeService recipes, JsonMapper json,
                        @Value("${app.recipe-chat.model}") String model,
                        @Value("${app.recipe-chat.gemini-key}") String geminiKey,
                        @Value("${app.recipe-chat.gemini-model}") String geminiModel) {
        this(recipes, json, model, modelClient("http://127.0.0.1:11434", 35),
            geminiKey.isBlank() ? null : modelClient("https://generativelanguage.googleapis.com", 8).mutate()
                .defaultHeader("x-goog-api-key", geminiKey.strip()).build(), geminiModel);
    }

    RecipeChatAi(RecipeService recipes, JsonMapper json, String model, RestClient client) {
        this(recipes, json, model, client, null, "");
    }

    RecipeChatAi(RecipeService recipes, JsonMapper json, String model, RestClient client,
                 RestClient gemini, String geminiModel) {
        this.recipes = recipes;
        this.json = json;
        this.model = model;
        this.client = client;
        this.gemini = gemini;
        this.geminiModel = geminiModel;
    }

    private static RestClient modelClient(String url, int timeoutSeconds) {
        var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
        var factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(Duration.ofSeconds(timeoutSeconds));
        return RestClient.builder().baseUrl(url).requestFactory(factory).build();
    }

    public RecipeSuggestions answer(RecipeQuestion question) {
        String message = Input.text(question.message(), "câu hỏi", 250);
        if (question.filters() != null) return recipes.suggestions(question);
        try {
            var answer = respond(question, message);
            if (answer != null) return answer;
        } catch (RestClientResponseException ex) {
            LOG.warn("Ollama returned HTTP {}", ex.getStatusCode().value());
        } catch (RestClientException | JacksonException ex) {
            LOG.warn("Ollama recipe chat failed ({})", ex.getClass().getSimpleName());
        }
        return recipes.suggestions(question);
    }

    private RecipeSuggestions respond(RecipeQuestion question, String message) {
        var prior = question.context();
        String normalized = RecipeChat.words(message);
        Long selected = prior == null ? null : prior.selectedRecipe();
        if (normalized.contains("goi y nguyen lieu thay the") && (normalized.contains("khong co nguyen lieu") || normalized.contains("ko co nguyen lieu"))) {
            return new RecipeSuggestions(List.of(), null, List.of(), RecipeChat.withSelection(prior, selected),
                "Có nhé. Bạn cho mình biết món đang nấu và nguyên liệu bị thiếu. Ví dụ, nếu thiếu hành tím để phi, "
                    + "bạn có thể thử một ít hành tây băm. Nếu bạn chưa có nguyên liệu nào, mình có thể gợi ý món ít nguyên liệu để đi mua.",
                selected);
        }
        Integer position = RecipeChatAdvice.recipePosition(normalized);
        if (position != null) {
            var shown = recentlyShown(question);
            if (position > 0 && position <= shown.size()) {
                Long id = shown.get(position - 1);
                if (id != null && id > 0) {
                    var answer = describeRecipe(question, message, id, "");
                    if (answer != null) return answer;
                }
            }
            return new RecipeSuggestions(List.of(), null, List.of(), RecipeChat.withSelection(prior, selected),
                shown.isEmpty() ? "Bạn hãy tìm món trước rồi chọn theo số thứ tự nhé."
                    : "Mình không tìm thấy món số " + position + " trong danh sách vừa gợi ý. Bạn chọn lại giúp mình nhé.",
                null);
        }
        if (selected != null && normalized.startsWith("con neu ") && RecipeChatAdvice.isSubstitutionQuestion(normalized)) {
            return describeRecipe(question, message, selected, "");
        }
        if (RecipeChatAdvice.isMissingFollowUp(normalized) && !RecipeChat.specifiesTimeFilter(normalized)) {
            if (selected == null && RecipeChatAdvice.hasKnownMissingIngredient(normalized)) {
                return recipes.suggestions(question);
            }
            return selected != null ? describeRecipe(question, message, selected, "")
                : substitutionWithoutRecipe(question, message);
        }
        if (RecipeChat.specifiesSearch(normalized) && !RecipeChatAdvice.asksForDirections(normalized)
            && (!RecipeChatAdvice.isSubstitutionQuestion(normalized)
                || (RecipeChat.specifiesTimeFilter(normalized) && RecipeChatAdvice.isMissingFollowUp(normalized)))) {
            return recipes.suggestions(question);
        }
        if (RecipeChat.expressesPreference(message) && !RecipeChatAdvice.asksForDirections(normalized)
            && !RecipeChatAdvice.isSubstitutionQuestion(normalized)) {
            var explicit = recipes.suggestions(question);
            if (explicit.context().preferred() != null) return explicit;
        }
        if (COOKING_EXPLANATION.matcher(normalized).find()) {
            return selected == null ? conversationalReply(question, message, null)
                : describeRecipe(question, message, selected, "");
        }

        var plan = generate(PLAN, PLAN_FORMAT, question.history(), message, 320);
        if (plan == null) return null;
        return switch (plan.path("action").asString("")) {
            case "search" -> {
                String query = shorten(plan.path("query").asString(""), 250);
                if (query.isBlank()) yield null;
                var search = new RecipeQuestion(query,
                    plan.path("keepFilters").asBoolean() ? question.context() : null, List.of());
                var additions = ingredientNames(plan.path("available"));
                var removals = ingredientNames(plan.path("excluded"));
                var time = plan.path("maxMinutes");
                Integer limit = time.isIntegralNumber() && time.canConvertToInt() && time.asInt() >= 0 && time.asInt() <= 1440
                    ? time.asInt() : null;
                boolean structured = !additions.isEmpty() || !removals.isEmpty() || limit != null;
                var found = structured ? recipes.suggestions(search, additions, removals, limit) : recipes.suggestions(search);
                if (!structured && found.recipes().isEmpty() && !query.equals(message)) {
                    var original = recipes.suggestions(question);
                    if (!original.recipes().isEmpty()) yield original;
                }
                yield found;
            }
            case "detail" -> {
                var id = plan.path("recipeId");
                Long requestedId = id.isIntegralNumber() && id.canConvertToLong() && id.asLong() > 0 ? id.asLong() : null;
                String title = shorten(plan.path("title").asString(""), 120);
                if (requestedId == null && title.isBlank()) requestedId = selected;
                var answer = describeRecipe(question, message, requestedId, title);
                if (answer == null && selected != null && !selected.equals(requestedId)
                    && RecipeChatAdvice.isSubstitutionQuestion(normalized)) {
                    yield describeRecipe(question, message, selected, "");
                }
                yield answer;
            }
            case "chat" -> {
                if (selected != null && RecipeChatAdvice.isSubstitutionQuestion(normalized)) {
                    yield describeRecipe(question, message, selected, "");
                }
                yield conversationalReply(question, message, selected);
            }
            default -> null;
        };
    }

    private RecipeSuggestions conversationalReply(RecipeQuestion question, String message, Long selected) {
        String reply = writeReply(ANSWER + "\nVới câu hỏi về kỹ thuật, giải thích trực tiếp kỹ thuật và lý do, không liệt kê món.",
            question.history(), message);
        return reply.isBlank() ? null : new RecipeSuggestions(List.of(), null, List.of(),
            RecipeChat.withSelection(question.context(), selected), reply, null);
    }

    private static List<Long> recentlyShown(RecipeQuestion question) {
        if (question.context() != null && question.context().shown() != null && !question.context().shown().isEmpty()) {
            return question.context().shown();
        }
        var history = question.history();
        if (history != null) {
            for (int i = history.size() - 1; i >= Math.max(0, history.size() - 8); i--) {
                var turn = history.get(i);
                if (turn != null && turn.recipes() != null && !turn.recipes().isEmpty()) {
                    return turn.recipes().stream().limit(3).map(card -> card == null ? null : card.id()).toList();
                }
            }
        }
        return List.of();
    }

    private static List<String> ingredientNames(JsonNode node) {
        if (!node.isArray()) return List.of();
        var names = new java.util.ArrayList<String>();
        for (var item : node) {
            if (names.size() == 12) break;
            String name = item.asString("").strip();
            if (!name.isEmpty() && name.length() <= 80) names.add(name);
        }
        return names;
    }

    private RecipeSuggestions substitutionWithoutRecipe(RecipeQuestion question, String message) {
        String reply = writeReply(ANSWER + "\nNgười dùng đang thiếu nguyên liệu. Gợi ý cách thay theo kiểu chế biến hoặc hỏi họ định nấu món gì. Không đề xuất lại nguyên liệu đang thiếu.",
            question.history(), message);
        return reply.isBlank() ? null : new RecipeSuggestions(List.of(), null, List.of(),
            RecipeChat.withSelection(question.context(), null), reply, null);
    }

    private RecipeSuggestions describeRecipe(RecipeQuestion question, String message, Long requestedId, String title) {
        var recipe = recipes.chatRecipe(requestedId, title);
        if (recipe.isEmpty()) return null;
        long id = ((Number) recipe.get("id")).longValue();
        ObjectNode details = json.valueToTree(recipe);
        details.remove("id");
        details.set("ingredients", json.readTree(details.path("ingredients").asString("[]")));
        details.set("steps", json.readTree(details.path("steps").asString("[]")));
        String normalized = RecipeChat.words(message);
        String directions = "";
        if (RecipeChatAdvice.asksForDirections(normalized)) {
            Integer step = RecipeChatAdvice.requestedStep(normalized);
            List<Map<String, Object>> rows = json.convertValue(details.path("steps"), new TypeReference<>() {});
            if (step != null) rows = rows.stream().filter(row -> step.equals(row.get("number"))).toList();
            directions = RecipeChatAdvice.formatDirections((String) recipe.get("title"), step, rows);
        }
        boolean substitution = RecipeChatAdvice.isSubstitutionQuestion(normalized) || normalized.contains(" thieu ");
        String reply = directions;
        if (directions.isEmpty() || substitution) {
            String advice = substitution ? RecipeChatAdvice.knownSubstitution(message) : "";
            if (advice.isBlank()) {
                if (substitution && directions.isEmpty()) details.remove("steps");
                String instructions = ANSWER + "\nCông thức đang nói đến:\n" + json.writeValueAsString(details);
                if (substitution) instructions += "\nChỉ nêu nguyên liệu thay và khác biệt cần lưu ý trong tối đa 2 câu. "
                    + "Bám đúng nguyên liệu bị thiếu trong câu mới nhất. Không nhắc lại cách nấu, các bước, hay tiêu đề công thức.";
                advice = writeReply(instructions, question.history(), message);
            }
            if (!advice.isBlank()) reply = directions.isEmpty() ? advice : directions + "\n\n" + advice;
        }
        if (reply.isBlank()) return null;
        return new RecipeSuggestions(List.of(), null, List.of(), RecipeChat.withSelection(question.context(), id), reply, id);
    }

    private String writeReply(String instructions, List<RecipeChatTurn> history, String message) {
        var answer = generate(instructions, ANSWER_FORMAT, history, message, 1400);
        return answer == null ? "" : answer.path("reply").asString("").strip();
    }

    private JsonNode generate(String instructions, String format, List<RecipeChatTurn> history, String message, int limit) {
        ArrayNode input = json.createArrayNode();
        input.addObject().put("role", "system").put("content", instructions + "\nTrả về JSON theo cấu trúc: " + format);
        addHistory(input, history);
        input.addObject().put("role", "user").put("content", message);
        if (gemini != null) {
            try {
                var result = generateWithGemini(input, format, limit);
                if (result != null) return result;
            } catch (RestClientResponseException ex) {
                LOG.warn("Gemini returned HTTP {}; trying Ollama", ex.getStatusCode().value());
            } catch (RestClientException | JacksonException ex) {
                LOG.warn("Gemini recipe chat failed ({}); trying Ollama", ex.getClass().getSimpleName());
            }
        }
        var body = json.createObjectNode().put("model", model).put("stream", false).put("think", false);
        body.putObject("options").put("num_ctx", 8192).put("num_predict", limit).put("temperature", 0);
        body.set("messages", input);
        body.set("format", json.readTree(format));
        var response = client.post().uri("/api/chat").contentType(MediaType.APPLICATION_JSON)
            .body(json.writeValueAsString(body)).retrieve().body(String.class);
        if (response == null) return null;
        var result = json.readTree(response);
        if (!result.path("done").asBoolean()) return null;
        String content = result.path("message").path("content").asString("");
        return content.isBlank() ? null : json.readTree(content);
    }

    private JsonNode generateWithGemini(ArrayNode input, String format, int limit) {
        var body = json.createObjectNode();
        body.putObject("systemInstruction").putArray("parts").addObject()
            .put("text", input.get(0).path("content").asString(""));
        var contents = body.putArray("contents");
        for (int i = 1; i < input.size(); i++) {
            var turn = input.get(i);
            contents.addObject().put("role", "assistant".equals(turn.path("role").asString("")) ? "model" : "user")
                .putArray("parts").addObject().put("text", turn.path("content").asString(""));
        }
        var config = body.putObject("generationConfig").put("responseMimeType", "application/json")
            .put("maxOutputTokens", limit);
        config.set("responseJsonSchema", json.readTree(format));
        config.putObject("thinkingConfig").put("thinkingLevel", "minimal");
        var response = gemini.post().uri("/v1beta/models/{model}:generateContent", geminiModel)
            .contentType(MediaType.APPLICATION_JSON).body(json.writeValueAsString(body)).retrieve().body(String.class);
        if (response == null) return null;
        var candidate = json.readTree(response).path("candidates").path(0);
        if (!"STOP".equals(candidate.path("finishReason").asString(""))) return null;
        var output = new StringBuilder();
        for (var part : candidate.path("content").path("parts")) {
            if (!part.path("thought").asBoolean(false)) output.append(part.path("text").asString(""));
        }
        if (output.toString().isBlank()) return null;
        var result = json.readTree(output.toString());
        return result.isObject() && (result.hasNonNull("action") || !result.path("reply").asString("").isBlank())
            ? result : null;
    }

    private void addHistory(ArrayNode input, List<RecipeChatTurn> history) {
        if (history == null) return;
        for (var turn : history.subList(Math.max(0, history.size() - 8), history.size())) {
            if (turn == null) continue;
            input.addObject().put("role", "user").put("content", shorten(turn.message(), 250));
            var assistant = json.createObjectNode().put("reply", shorten(turn.reply(), 800));
            if (turn.recipeId() != null) assistant.put("recipe_id", turn.recipeId());
            var cards = assistant.putArray("cards");
            if (turn.recipes() != null) {
                turn.recipes().stream().limit(3).filter(card -> card != null && card.id() > 0)
                    .forEach(card -> cards.addObject().put("id", card.id()).put("title", shorten(card.title(), 200)));
            }
            input.addObject().put("role", "assistant").put("content", json.writeValueAsString(assistant));
        }
    }

    private static String shorten(String value, int max) {
        if (value == null || value.isBlank()) return "";
        String text = value.strip();
        if (text.length() <= max) return text;
        int end = Character.isHighSurrogate(text.charAt(max - 1)) ? max - 1 : max;
        return text.substring(0, end);
    }
}
