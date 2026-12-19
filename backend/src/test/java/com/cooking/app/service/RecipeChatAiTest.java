package com.cooking.app.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withTooManyRequests;

import com.cooking.app.dto.CookingDtos.*;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

class RecipeChatAiTest {
    private final JsonMapper json = JsonMapper.builder().build();
    private final RecipeService recipes = mock(RecipeService.class);

    @Test
    void sendsRecentConversationToGemini() {
        var builder = RestClient.builder().baseUrl("https://generativelanguage.googleapis.com")
            .defaultHeader("x-goog-api-key", "test-key");
        var server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("https://generativelanguage.googleapis.com/v1beta/models/test-gemini:generateContent"))
            .andExpect(header("x-goog-api-key", "test-key"))
            .andExpect(jsonPath("$.contents[0].parts[0].text").value("Tôi có trứng"))
            .andExpect(jsonPath("$.contents[1].role").value("model"))
            .andExpect(jsonPath("$.generationConfig.responseJsonSchema.required[0]").value("reply"))
            .andRespond(withSuccess(json.writeValueAsString(Map.of("candidates", List.of(Map.of(
                "finishReason", "STOP", "content", Map.of("parts",
                List.of(Map.of("text", "{\"reply\":\"Đảo nhẹ để trứng mềm.\"}"))))))), MediaType.APPLICATION_JSON));
        var chat = new RecipeChatAi(recipes, json, "test-ollama", RestClient.create(), builder.build(), "test-gemini");
        var answer = chat.answer(new RecipeQuestion("Vì sao nên đảo nhẹ?", null,
            List.of(new RecipeChatTurn("Tôi có trứng", "Bạn có thể làm trứng xào.", List.of(), null))));
        assertEquals("Đảo nhẹ để trứng mềm.", answer.reply());
        server.verify();
    }

    @Test
    void fallsBackToOllamaWhenGeminiQuotaRunsOut() {
        var gemini = RestClient.builder();
        var geminiServer = MockRestServiceServer.bindTo(gemini).build();
        geminiServer.expect(requestTo("/v1beta/models/test-gemini:generateContent")).andRespond(withTooManyRequests());
        var ollama = RestClient.builder();
        var ollamaServer = MockRestServiceServer.bindTo(ollama).build();
        ollamaServer.expect(requestTo("/api/chat"))
            .andRespond(withSuccess(response(Map.of("reply", "Có thể dùng hẹ.")), MediaType.APPLICATION_JSON));
        var chat = new RecipeChatAi(recipes, json, "test-ollama", ollama.build(), gemini.build(), "test-gemini");
        assertEquals("Có thể dùng hẹ.", chat.answer(new RecipeQuestion("Vì sao nên thêm hẹ sau cùng?", null, List.of())).reply());
        geminiServer.verify();
        ollamaServer.verify();
    }

    @Test
    void explainsSubstitutionWhenTheUserHasNotNamedAnIngredient() {
        var chat = new RecipeChatAi(recipes, json, "test-ollama", RestClient.create());
        var result = chat.answer(new RecipeQuestion(
            "Thế t ko có nguyên liệu thì app có gợi ý nguyên liệu thay thế ko An", null, List.of()));
        assertTrue(result.reply().contains("hành tây"));
        verifyNoInteractions(recipes);
    }

    @Test
    void keepsTheNamedMissingIngredientInARecipeFollowUp() {
        when(recipes.chatRecipe(42L, "")).thenReturn(Map.of(
            "id", 42L, "title", "Chả trứng hấp", "ingredients", "[]", "steps", "[]"));
        var chat = new RecipeChatAi(recipes, json, "test-ollama", RestClient.create());
        var result = chat.answer(new RecipeQuestion("Còn nếu thiếu hành tím thì thay bằng gì?",
            RecipeChat.withSelection(null, 42L), List.of()));
        assertEquals(42L, result.recipeId());
        assertTrue(result.reply().startsWith("Dùng một ít hành tây băm"));
    }

    @Test
    void cooksTheThirdDisplayedRecipeUsingStoredDirections() {
        when(recipes.chatRecipe(33L, "")).thenReturn(Map.of(
            "id", 33L, "title", "Canh gà măng chua lá giang", "ingredients", "[]",
            "steps", "[{\"number\":1,\"instruction\":\"Rửa lá giang.\"}]"));
        var chat = new RecipeChatAi(recipes, json, "test", RestClient.create());
        var history = List.of(new RecipeChatTurn("Gợi ý món gà", "Có ba món", List.of(
            new RecipeReference(11L, "Cánh gà chiên ngũ cốc"),
            new RecipeReference(22L, "Thịt gà kho kim chi"),
            new RecipeReference(33L, "Canh gà măng chua lá giang")), null));
        var answer = chat.answer(new RecipeQuestion("Nấu món 3 đii", null, history));
        assertEquals(33L, answer.recipeId());
        assertTrue(answer.reply().contains("Rửa lá giang."));
        assertTrue(answer.reply().contains("Canh gà măng chua lá giang"));
        verify(recipes).chatRecipe(33L, "");
        verifyNoMoreInteractions(recipes);
    }

    @Test
    void answersBeefSubstitutionWithoutRepeatingCookingSteps() {
        when(recipes.chatRecipe(42L, "")).thenReturn(Map.of(
            "id", 42L, "title", "Canh thịt bò cải xoong", "ingredients", "[]", "steps", "[]"));
        var chat = new RecipeChatAi(recipes, json, "test-ollama", RestClient.create());
        var result = chat.answer(new RecipeQuestion("Không có bò thì thay thế bằng gì được",
            RecipeChat.withSelection(null, 42L), List.of()));
        assertEquals(42L, result.recipeId());
        assertTrue(result.reply().startsWith("Bạn có thể thay thịt bò bằng thịt heo"));
        assertTrue(!result.reply().contains("Cách nấu"));
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {
        "Vì sao nên đảo trứng nhẹ tay?", "vi sao nen dao trung nhe tay"
    })
    void answersTechniqueQuestionsWithoutReturningRecipeCards(String message) {
        var builder = RestClient.builder();
        var server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("/api/chat")).andExpect(jsonPath("$.format.required[0]").value("reply"))
            .andRespond(withSuccess(response(Map.of("reply", "Đảo nhẹ để giữ phần trứng mềm.")), MediaType.APPLICATION_JSON));
        var answer = new RecipeChatAi(recipes, json, "test-model", builder.build())
            .answer(new RecipeQuestion(message, null, List.of()));
        assertTrue(answer.recipes().isEmpty());
        assertTrue(answer.reply().contains("trứng mềm"));
        server.verify();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
        "Nhà có trứng và cà chua,Tầm 10 phút thôi nhưng hết cà chua và có thêm đậu hũ",
        "nha co trung va ca chua,tam 10 phut thoi nhung het ca chua va co them dau hu"
    })
    void updatesTimeAddsAndRemovesIngredientsInOneFollowUp(String initial, String followUp) {
        var catalog = new java.util.LinkedHashMap<String, String>();
        RecipeChat.addCommonIngredients(catalog);
        catalog.put("ca chua", "cà chua");
        var prior = RecipeChat.parse(initial, null, catalog).context();
        var after = RecipeChat.parse(followUp, prior, catalog).context();
        assertEquals(10, after.maxMinutes());
        assertEquals(List.of("trung", "dau hu"), after.ingredients());
        assertEquals(List.of("ca chua"), after.excluded());
        var continued = RecipeChat.parse("goi y mon khac", after, catalog).context();
        assertEquals(after.ingredients(), continued.ingredients());
        assertEquals(after.excluded(), continued.excluded());
        assertEquals(10, continued.maxMinutes());
    }

    @Test
    void sendsStructuredModelChangesToTheRecipeCatalog() {
        var builder = RestClient.builder();
        var server = MockRestServiceServer.bindTo(builder).build();
        var items = List.of("đậu hũ");
        var missing = List.of("cà chua");
        var context = RecipeChat.withSelection(null, null);
        var history = List.of(new RecipeChatTurn("Có trứng và cà chua", "Mình đã tìm được món.", List.of(), null));
        var result = new RecipeSuggestions(List.of("đậu hũ"), 10, List.of(), context, "Không có món phù hợp.", null);
        when(recipes.suggestions(new RecipeQuestion("Gợi ý món khác", context, List.of()), items, missing, 10))
            .thenReturn(result);
        server.expect(requestTo("/api/chat")).andExpect(jsonPath("$.messages[1].content").value("Có trứng và cà chua"))
            .andRespond(withSuccess(response(Map.of("action", "search", "query", "Gợi ý món khác",
                "keepFilters", true, "available", items, "excluded", missing, "maxMinutes", 10)), MediaType.APPLICATION_JSON));
        var chat = new RecipeChatAi(recipes, json, "test-model", builder.build());
        assertEquals(result, chat.answer(new RecipeQuestion("Rút ngắn thời gian và đổi theo đồ mình vừa mua nhé", context, history)));
        server.verify();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"10 phut thi sao,10", "10phut,10", "Dưới 10 phút,9"})
    void appliesTheRequestedTimeLimitWithoutLosingTheIngredients(String message, int minutes) {
        var catalog = new java.util.LinkedHashMap<String, String>();
        RecipeChat.addCommonIngredients(catalog);
        catalog.put("ca chua", "cà chua");
        var prior = RecipeChat.parse("Có trứng và cà chua", null, catalog).context();
        var question = new RecipeQuestion(message, prior, List.of());
        var context = RecipeChat.parse(message, prior, catalog).context();
        assertEquals(minutes, context.maxMinutes());
        assertEquals(List.of("trung", "ca chua"), context.ingredients());
        var result = new RecipeSuggestions(List.of("trứng", "cà chua"), minutes, List.of(), context,
            "Không có món trong giới hạn thời gian.", null);
        when(recipes.suggestions(question)).thenReturn(result);
        var builder = RestClient.builder();
        var server = MockRestServiceServer.bindTo(builder).build();
        assertEquals(result, new RecipeChatAi(recipes, json, "test-model", builder.build()).answer(question));
        server.verify();
    }

    @Test
    void treatsMissingChickenWingsAsASubstitutionQuestionEvenWithATypo() {
        assertTrue(RecipeChatAdvice.isMissingFollowUp(RecipeChat.words("Không còn cánh gà thì sao?")));
        assertTrue(RecipeChatAdvice.isMissingFollowUp(RecipeChat.words("Không còn cánh gà thịt sao")));
    }

    @Test
    void readsTheSecondRecipeFromChatHistoryBeforeAnswering() {
        var builder = RestClient.builder();
        var server = MockRestServiceServer.bindTo(builder).build();
        var chat = new RecipeChatAi(recipes, json, "test-model", builder.build());
        var previous = new RecipeChatTurn("Gợi ý món gà", "Có hai món.",
            List.of(new RecipeReference(41, "Gà luộc"), new RecipeReference(72, "Gà kho gừng")), null);
        var context = new RecipeChatContext(List.of(), List.of(), null, null, false, false,
            List.of(41L, 72L), "ga", List.of(41L, 72L), null);
        when(recipes.chatRecipe(72L, "")).thenReturn(Map.of(
            "id", 72L, "title", "Gà kho gừng",
            "ingredients", "[{\"name\":\"Gừng\"}]", "steps", "[{\"number\":1,\"instruction\":\"Ướp với gừng\"}]"));
        server.expect(requestTo("/api/chat"))
            .andExpect(jsonPath("$.think").value(false))
            .andExpect(jsonPath("$.messages[1].content").value("Gợi ý món gà"))
            .andExpect(request -> {
                var requestBody = (MockClientHttpRequest) request;
                var input = json.readTree(requestBody.getBodyAsString()).path("messages");
                assertEquals(72, json.readTree(input.get(2).path("content").asString()).path("cards").get(1).path("id").asInt());
                assertEquals("Món gợi ý sau cùng nấu sao nếu thiếu gừng?", input.get(3).path("content").asString());
            })
            .andRespond(withSuccess(response(Map.of("action", "detail", "recipeId", 72)), MediaType.APPLICATION_JSON));
        server.expect(requestTo("/api/chat"))
            .andExpect(jsonPath("$.format.required[0]").value("reply"))
            .andExpect(request -> {
                var requestBody = (MockClientHttpRequest) request;
                var input = json.readTree(requestBody.getBodyAsString()).path("messages");
                assertTrue(input.get(0).path("content").asString().contains("Ướp với gừng"));
            })
            .andRespond(withSuccess(response(Map.of("reply", "Món thứ hai là gà kho gừng.")),
                MediaType.APPLICATION_JSON));

        var answer = chat.answer(new RecipeQuestion("Món gợi ý sau cùng nấu sao nếu thiếu gừng?", context, List.of(previous)));

        assertEquals(72L, answer.recipeId());
        assertEquals(72L, answer.context().selectedRecipe());
        assertEquals(context.shown(), answer.context().shown());
        assertTrue(answer.reply().contains("Ướp với gừng"));
        assertTrue(answer.reply().contains("Món thứ hai là gà kho gừng."));
        server.verify();
    }

    @Test
    void usesNewChickenPreferenceInsteadOfThePreviousBeefSearch() {
        var catalog = new java.util.LinkedHashMap<String, String>();
        RecipeChat.addCommonIngredients(catalog);
        var previous = RecipeChat.parse("Có thịt bò", null, catalog).context();
        var question = new RecipeQuestion("Tôi thích gà", previous, List.of());
        var current = RecipeChat.parse(question.message(), previous, catalog).context();
        assertEquals("ga", current.preferred());
        assertTrue(current.ingredients().isEmpty());
        var answer = new RecipeSuggestions(List.of(), null,
            List.of(new RecipeSuggestion(72, "Gà kho gừng", 25, List.of(), List.of())),
            current, "Mình tìm được món với gà.", null);
        when(recipes.suggestions(question)).thenReturn(answer);
        var builder = RestClient.builder();
        var server = MockRestServiceServer.bindTo(builder).build();
        assertEquals(answer, new RecipeChatAi(recipes, json, "test-model", builder.build()).answer(question));
        server.verify();
    }

    @Test
    void fallsBackToTheRecipeSearchWhenTheProviderIsUnavailable() {
        var builder = RestClient.builder();
        var server = MockRestServiceServer.bindTo(builder).build();
        var chat = new RecipeChatAi(recipes, json, "test-model", builder.build());
        var question = new RecipeQuestion("Tối nay ăn gì?", null, List.of());
        var fallback = new RecipeSuggestions(List.of(), null, List.of(), null, "Món với thịt bò", null);
        when(recipes.suggestions(question)).thenReturn(fallback);
        server.expect(requestTo("/api/chat"))
            .andRespond(withTooManyRequests());

        assertEquals(fallback, chat.answer(question));
        server.verify();
    }

    private String response(Map<String, Object> output) {
        return json.writeValueAsString(Map.of("done", true,
            "message", Map.of("role", "assistant", "content", json.writeValueAsString(output))));
    }
}
