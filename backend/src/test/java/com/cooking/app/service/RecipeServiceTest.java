package com.cooking.app.service;

import com.cooking.app.repository.CookingRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class RecipeServiceTest {
    @Test
    void keywordPredicatesAreSeparatedFromCatalogPredicate() {
        var repository = mock(CookingRepository.class);
        var recipes = new RecipeService(repository);

        recipes.list(1L, "catalog", "thit bo", null, null, null, null, "fast", 0);

        var query = ArgumentCaptor.forClass(String.class);
        verify(repository).rows(query.capture(), any(Object[].class));
        String normalized = query.getValue().replaceAll("\\s+", " ");
        assertTrue(normalized.contains("IS NULL AND (r.title"));
        assertTrue(normalized.contains(")) AND (r.title"));
    }
}
