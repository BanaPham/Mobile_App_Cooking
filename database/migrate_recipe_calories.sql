USE CookingAppDB;
GO

SET XACT_ABORT ON;

IF OBJECT_ID(N'dbo.Recipes', N'U') IS NULL
    THROW 50001, 'Run cooking_app_schema.sql before migrating recipe calories.', 1;

BEGIN TRANSACTION;

IF COL_LENGTH(N'dbo.Recipes', N'calories') IS NULL
    ALTER TABLE dbo.Recipes ADD calories FLOAT NULL;

IF OBJECT_ID(N'dbo.Recipe_Nutrition', N'U') IS NOT NULL
    EXEC sys.sp_executesql N'
        UPDATE r
        SET r.calories = n.calories
        FROM dbo.Recipes AS r
        JOIN dbo.Recipe_Nutrition AS n ON n.recipe_id = r.recipe_id
        WHERE r.calories IS NULL AND n.calories IS NOT NULL;';

COMMIT TRANSACTION;
