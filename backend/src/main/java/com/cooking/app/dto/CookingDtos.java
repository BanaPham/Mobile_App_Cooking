package com.cooking.app.dto;

import java.math.BigDecimal;
import java.util.List;

public final class CookingDtos {
    private CookingDtos() {}

    public record StepInput(String title, String instruction, String tip, String imageUrl, Integer timerSeconds) {}
    public record IngredientInput(Integer ingredientId, BigDecimal quantity, String unit, String note) {}
    public record RecipeEdit(String title, String description, Integer servings, Integer cookMinutes, String difficulty,
                             List<IngredientInput> ingredients, List<StepInput> steps) {}
    public record ShoppingAdd(Integer servings) {}
    public record ShoppingItemInput(String name, BigDecimal quantity, String unit) {}
    public record Purchased(Boolean purchased) {}
    public record Review(Integer rating) {}
    public record RecipeQuestion(String message, RecipeChatContext context, List<RecipeChatTurn> history,
                                 RecipeSearchFilters filters) {
        public RecipeQuestion(String message, RecipeChatContext context, List<RecipeChatTurn> history) {
            this(message, context, history, null);
        }
    }
    public record RecipeSearchFilters(List<String> available, List<String> excluded, Integer maxMinutes,
                                      boolean fromFridge, List<String> expiring) {
        public RecipeSearchFilters(List<String> available, List<String> excluded, Integer maxMinutes, boolean fromFridge) {
            this(available, excluded, maxMinutes, fromFridge, List.of());
        }
    }
    public record RecipeChatTurn(String message, String reply, List<RecipeReference> recipes, Long recipeId) {}
    public record RecipeReference(long id, String title) {}
    public record RecipeChatContext(List<String> ingredients, List<String> excluded, Integer maxMinutes,
                                    String category, boolean quick, boolean easy, List<Long> seen,
                                    String preferred, List<Long> shown, Long selectedRecipe) {}
    public record RecipeSuggestion(long id, String title, int cookMinutes, List<String> available, List<String> missing,
                                   String imageUrl) {
        public RecipeSuggestion(long id, String title, int cookMinutes, List<String> available, List<String> missing) {
            this(id, title, cookMinutes, available, missing, null);
        }
    }
    public record RecipeSuggestions(List<String> recognized, Integer maxMinutes, List<RecipeSuggestion> recipes,
                                    RecipeChatContext context, String reply, Long recipeId, RecipeSearchFilters filters) {
        public RecipeSuggestions(List<String> recognized, Integer maxMinutes, List<RecipeSuggestion> recipes,
                                 RecipeChatContext context, String reply, Long recipeId) {
            this(recognized, maxMinutes, recipes, context, reply, recipeId, null);
        }
    }
    public record PostInput(String type, String title, String content, Long recipeId, List<String> images) {}
    public record CommentInput(String content, Long parentId) {}
    public record LikeInput(Boolean liked) {}
    public record Id(long id) {}
}
