-- Assign estimated difficulty to published recipes without a known level.
SET NOCOUNT ON;
SET XACT_ABORT ON;

UPDATE r
SET difficulty = CASE
    WHEN r.cook_time_mins >= 60 OR steps.total >= 6 OR ingredients.total >= 12 THEN N'Khó'
    WHEN r.cook_time_mins BETWEEN 1 AND 30 AND steps.total <= 3 AND ingredients.total <= 8 THEN N'Dễ'
    ELSE N'Trung bình'
END
FROM dbo.Recipes AS r
CROSS APPLY (SELECT COUNT(*) AS total FROM dbo.Recipe_Steps AS s WHERE s.recipe_id = r.recipe_id) AS steps
CROSS APPLY (SELECT COUNT(*) AS total FROM dbo.Recipe_Ingredients AS i WHERE i.recipe_id = r.recipe_id) AS ingredients
WHERE r.visibility = 'PUBLIC' AND r.status = 'PUBLISHED'
  AND r.parent_recipe_id IS NULL
  AND r.difficulty = N'Chưa rõ'
  AND steps.total > 0 AND ingredients.total > 0;

SELECT difficulty, COUNT(*) AS total
FROM dbo.Recipes
WHERE visibility = 'PUBLIC' AND status = 'PUBLISHED' AND parent_recipe_id IS NULL
GROUP BY difficulty;
