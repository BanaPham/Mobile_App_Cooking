USE CookingAppDB;
GO

SET ANSI_NULLS ON;
SET ANSI_PADDING ON;
SET ANSI_WARNINGS ON;
SET ARITHABORT ON;
SET CONCAT_NULL_YIELDS_NULL ON;
SET QUOTED_IDENTIFIER ON;
SET NUMERIC_ROUNDABORT OFF;
SET NOCOUNT ON;
SET XACT_ABORT ON;

BEGIN TRY
    BEGIN TRANSACTION;

    -- 100 tài khoản mẫu.
    DECLARE @SeedUsers TABLE (
        n INT PRIMARY KEY,
        email VARCHAR(254) COLLATE Latin1_General_100_CI_AS NOT NULL,
        full_name NVARCHAR(120) NOT NULL
    );

    INSERT INTO @SeedUsers (n, email, full_name)
    SELECT
        h.n * 10 + g.n + 1,
        CONCAT(
            'seed.vietapp.',
            RIGHT(CONCAT('000', h.n * 10 + g.n + 1), 3),
            '@example.invalid'
        ),
        CONCAT(h.ten, N' ', g.ten)
    FROM (VALUES
        (0,N'Nguyễn'), (1,N'Trần'), (2,N'Lê'), (3,N'Phạm'), (4,N'Võ'),
        (5,N'Bùi'), (6,N'Đặng'), (7,N'Đỗ'), (8,N'Hồ'), (9,N'Phan')
    ) AS h(n, ten)
    CROSS JOIN (VALUES
        (0,N'Minh Anh'), (1,N'Thanh Tùng'), (2,N'Ngọc Mai'),
        (3,N'Gia Hân'), (4,N'Hoàng Nam'), (5,N'Phương Linh'),
        (6,N'Quốc Huy'), (7,N'Thảo Vy'), (8,N'Nhật Minh'), (9,N'Khánh An')
    ) AS g(n, ten);

    INSERT INTO dbo.Users (email, password_hash, full_name, account_status)
    SELECT email, 'SEED_ACCOUNT_LOGIN_DISABLED', full_name, 'LOCKED'
    FROM @SeedUsers AS s
    WHERE NOT EXISTS (
        SELECT 1 FROM dbo.Users AS u WHERE u.email = s.email
    );

    DECLARE @Users TABLE (n INT PRIMARY KEY, user_id BIGINT NOT NULL);

    INSERT INTO @Users
    SELECT s.n, u.user_id
    FROM @SeedUsers AS s
    JOIN dbo.Users AS u ON u.email = s.email;

    -- Mỗi chủ đề có 5 nội dung bài viết và 6 bình luận liên quan.
    DECLARE @Topics TABLE (
        id INT PRIMARY KEY,
        dish NVARCHAR(80),
        p1 NVARCHAR(300), p2 NVARCHAR(300), p3 NVARCHAR(300),
        p4 NVARCHAR(300), p5 NVARCHAR(300),
        c1 NVARCHAR(300), c2 NVARCHAR(300), c3 NVARCHAR(300),
        c4 NVARCHAR(300), c5 NVARCHAR(300), c6 NVARCHAR(300)
    );

    INSERT INTO @Topics VALUES
    (1,N'Canh chua cá',
     N'Mọi người cho me vào lúc nào để vị chua dịu và không lấn vị cá?',
     N'Mình dằm me với nước nóng rồi lọc hạt trước khi nêm. Nhà bạn dùng me hay quả sấu?',
     N'Nếu chỉ nấu hai phần canh, nên cho dứa ngay từ đầu hay gần cuối?',
     N'Mình thường thêm bạc hà và giá gần cuối để rau còn giòn. Mọi người hay thêm rau gì?',
     N'Mình muốn nấu canh chua cá tối nay. Ai có mẹo giảm mùi tanh mà vẫn giữ vị ngọt của nước canh?',
     N'Mình lọc nước me riêng, thêm từng ít rồi nếm lại vì me mỗi loại chua khác nhau.',
     N'Nhà mình dùng dứa chín để nước canh có vị ngọt nhẹ.',
     N'Cho cá vào khi nước đã sôi và hạn chế đảo nhiều để miếng cá không vỡ.',
     N'Mình cho giá lúc gần tắt bếp, ăn vẫn còn giòn.',
     N'Ngò om và ngò gai thêm sau cùng sẽ thơm hơn.',
     N'Mình thường nêm nước mắm gần cuối rồi chỉnh lại vị chua ngọt.'),

    (2,N'Cơm tấm',
     N'Mọi người pha nước mắm cơm tấm thế nào để vừa ngọt vừa chua nhẹ?',
     N'Mình muốn nướng sườn bằng nồi chiên. Làm sao để mặt sườn không bị khô?',
     N'Nấu cơm tấm cho hai người thì ngâm gạo trước có giúp cơm tơi hơn không?',
     N'Mình làm mỡ hành riêng để ai thích thì tự chan. Bạn thường dùng thêm đồ chua gì?',
     N'Lần đầu làm cơm tấm tại nhà, nên chuẩn bị phần nào trước để lúc ăn mọi thứ còn nóng?',
     N'Mình hòa tan đường với nước ấm trước rồi mới thêm nước mắm và chanh.',
     N'Sườn nên để miếng có độ dày đều để dễ canh lúc nướng.',
     N'Gạo tấm dễ nhão nếu nhiều nước, lần đầu mình nấu thử một mẻ nhỏ.',
     N'Đồ chua cà rốt và củ cải giúp đĩa cơm đỡ ngấy.',
     N'Mình làm đồ chua và nước mắm trước, nướng sườn gần giờ ăn.',
     N'Mỡ hành để riêng rất tiện, nhất là khi có người không ăn hành.'),

    (3,N'Bánh tráng trộn',
     N'Trộn bánh tráng trước khi ăn bao lâu thì sợi mềm mà vẫn có độ dai?',
     N'Mình muốn làm bánh tráng trộn ít cay. Có thể giảm sa tế và tăng vị gì?',
     N'Mọi người dùng xoài xanh hay xoài hơi chín khi làm bánh tráng trộn?',
     N'Mình để riêng hành phi và đậu phộng đến lúc ăn mới rắc. Cách này giữ giòn khá tốt.',
     N'Nếu mang bánh tráng trộn đi học, nên chia các phần nguyên liệu ra sao?',
     N'Mình trộn từng phần ngay trước khi ăn để bánh tráng không bị bết.',
     N'Xoài xanh bào sợi làm vị chua rõ hơn. Mình vắt bớt nước nếu xoài nhiều nước.',
     N'Giảm sa tế rồi thêm chút tắc là vị vẫn đậm.',
     N'Mình đựng nước trộn trong hộp nhỏ riêng, tới nơi mới thêm.',
     N'Hành phi và đậu phộng rắc sau cùng vẫn giòn.',
     N'Nếu bánh tráng mỏng thì thêm nước trộn từng ít, dễ điều chỉnh hơn.'),

    (4,N'Chè đậu xanh',
     N'Mọi người ngâm đậu xanh bao lâu để đậu chín bở mà hạt vẫn đẹp?',
     N'Mình tách phần nước cốt dừa để người ăn tự thêm. Có ai làm vậy không?',
     N'Nếu muốn chè ít ngọt, nên dùng đậu nguyên hạt hay đậu đã cà vỏ?',
     N'Mình đợi đậu mềm mới cho đường. Chè để lạnh hôm sau đặc hơn hẳn.',
     N'Có cách nào làm chè đậu xanh sánh nhẹ mà không cần cho nhiều bột không?',
     N'Đậu cà vỏ dễ nấu mềm hơn, hợp khi bạn muốn chè mịn.',
     N'Mình cho đường sau khi hạt mềm để dễ canh độ ngọt.',
     N'Nấu lửa nhỏ ở cuối giúp đậu bớt nát nếu muốn giữ hạt.',
     N'Nước cốt dừa để riêng thì dễ điều chỉnh độ béo.',
     N'Mình nghiền một phần đậu rồi khuấy lại vào nồi để chè sánh tự nhiên.',
     N'Chè để lạnh thường đặc hơn, lúc nấu mình chừa thêm chút nước.'),

    (5,N'Cà phê sữa đá',
     N'Mọi người có ủ cà phê với ít nước trước khi rót đầy phin không?',
     N'Phin nhà mình chảy quá nhanh. Mình nên chỉnh độ xay hay chỉnh cách đặt nắp gài?',
     N'Mình muốn cà phê sữa đá ít ngọt nhưng vẫn có mùi sữa. Nên giảm sữa đến mức nào?',
     N'Mình khuấy sữa với cà phê trước khi thêm đá. Ly cà phê đều vị hơn hẳn.',
     N'Dùng đá viên lớn có giúp ly cà phê đỡ nhạt khi uống chậm không?',
     N'Mình ủ bằng một ít nước nóng trước để bột cà phê thấm đều.',
     N'Nếu chảy nhanh, thử chỉnh bột mịn hơn một chút ở lần pha sau.',
     N'Mình chỉ đặt nắp gài nhẹ để dễ kiểm soát tốc độ nhỏ giọt.',
     N'Cho sữa đặc từng ít rồi nếm sẽ dễ tìm độ ngọt hợp hơn.',
     N'Đá viên lớn thường tan chậm hơn đá vụn.',
     N'Mình tráng phin trước bằng nước nóng để làm ấm dụng cụ.'),

    (6,N'Đậu hũ sốt cà chua',
     N'Mọi người áp chảo đậu trước hay cho đậu vào sốt trực tiếp?',
     N'Mình muốn sốt cà chua sánh tự nhiên. Có nên gọt vỏ cà trước không?',
     N'Nếu nấu món này cho người ăn chay, bạn dùng gia vị gì cho sốt đậm đà?',
     N'Mình cho một ít nấm băm vào sốt đậu hũ, ăn cùng cơm nóng rất hợp.',
     N'Làm sao để lật miếng đậu mà không bị vỡ khi nấu sốt?',
     N'Mình thấm khô đậu rồi áp chảo nhẹ để miếng đậu giữ dáng.',
     N'Cà chua chín mềm dễ nấu thành sốt hơn.',
     N'Mình dùng nước tương và kiểm tra hạt nêm là loại chay.',
     N'Cho đậu vào khi sốt đã sánh rồi lắc nhẹ chảo thay vì đảo liên tục.',
     N'Nấm băm thêm vị ngọt, nhưng mình xào bớt nước trước.',
     N'Có thể gọt vỏ cà nếu thích sốt mịn, nhà mình thường để nguyên.'),

    (7,N'Gỏi cuốn',
     N'Bánh tráng của mình hay rách lúc cuốn. Có phải do nhúng nước lâu quá không?',
     N'Mọi người thích gỏi cuốn chấm tương đậu hay nước mắm chua ngọt?',
     N'Mình chuẩn bị rau và bún trước. Khi nào nên cuốn để bánh tráng không bị cứng?',
     N'Mình xếp tôm gần mép cuối để cuốn xong nhìn thấy tôm qua lớp bánh tráng.',
     N'Có mẹo nào để cuốn gỏi đều tay mà không làm bánh tráng bị rách?',
     N'Mình chỉ làm ẩm nhanh rồi đợi bánh tự mềm trên mặt thớt.',
     N'Rau nên ráo nước để cuốn không bị ướt bên trong.',
     N'Cho ít nhân ở cuốn đầu để dễ căn độ chặt.',
     N'Mình thích tương đậu có rắc thêm đậu phộng giã.',
     N'Cuốn gần giờ ăn thường mềm ngon hơn.',
     N'Xếp tôm ở mép cuối nhìn đẹp, nhớ chừa mép hai bên để gấp.'),

    (8,N'Thịt kho trứng',
     N'Mọi người cho trứng vào từ đầu hay sau khi thịt bắt đầu mềm?',
     N'Mình kho bằng nước dừa, làm sao giữ món có vị ngọt nhẹ?',
     N'Kho một nồi nhỏ cho hai người thì chọn phần thịt nào để không bị khô?',
     N'Mình kho lửa nhỏ và vớt bọt ở đầu. Nước kho nhìn trong hơn.',
     N'Nước kho còn nhiều mà thịt đã mềm thì mọi người xử lý ra sao?',
     N'Mình cho trứng luộc vào sau khi thịt đã kho được một lúc.',
     N'Ba chỉ có lớp nạc mỡ xen kẽ nên hợp kiểu kho lâu.',
     N'Dùng nước dừa rồi nếm lại trước khi cho thêm đường.',
     N'Mình để lửa nhỏ cho nước kho rút từ từ và dễ canh.',
     N'Có thể gắp thịt ra trước rồi cô phần nước kho nếu muốn sánh hơn.',
     N'Ăn kèm dưa giá hoặc rau luộc sẽ đỡ ngấy.'),

    (9,N'Rau muống xào tỏi',
     N'Rau muống xào của mình hay ra nhiều nước. Có mẹo nào để rau ráo và vẫn giòn?',
     N'Mọi người có chần rau trước khi xào tỏi không?',
     N'Mình muốn tỏi vàng giòn nhưng không bị cháy. Nên cho vào lúc nào?',
     N'Mình chia rau thành hai mẻ vì chảo nhỏ. Rau giữ màu xanh tốt hơn.',
     N'Nếu thích rau muống còn giòn, phần cọng và lá nên vào chảo cùng lúc không?',
     N'Mình để rau thật ráo rồi mới cho vào chảo nóng.',
     N'Cọng dày có thể cho vào trước, lá cho sau để chín đều.',
     N'Chảo nhỏ thì chia mẻ sẽ dễ đảo và ít ra nước.',
     N'Mình phi một phần tỏi trước, phần tỏi giòn để rắc lúc dọn.',
     N'Nếu có chần, nhớ để rau ráo trước khi xào.',
     N'Mình nêm gần cuối và dọn ngay khi rau vừa chín.'),

    (10,N'Bún riêu',
     N'Làm sao để riêu kết thành mảng và nước bún không bị đục?',
     N'Mọi người xào cà chua riêng hay cho thẳng vào nồi bún riêu?',
     N'Mình muốn bún riêu có vị chua nhẹ. Cà chua đã đủ hay cần thêm me?',
     N'Mình dọn mắm tôm riêng để mỗi người tự nêm. Bạn hay ăn bún riêu với rau gì?',
     N'Khi nấu bún riêu tại nhà, có thể chuẩn bị phần nước dùng trước không?',
     N'Mình đun nhẹ để riêu nổi dần rồi tránh khuấy mạnh.',
     N'Xào một phần cà chua riêng giúp nước có màu đẹp hơn.',
     N'Cà chua chín thường đã có vị chua dịu, mình nếm rồi mới thêm me.',
     N'Nhà mình ăn với rau muống bào và giá.',
     N'Để mắm tôm riêng rất tiện cho người thích vị nhẹ.',
     N'Mình chuẩn bị nước dùng trước, còn trụng bún sát giờ ăn.');

    -- Dùng công thức công khai đã xuất bản cho các tương tác mẫu.
    DECLARE @Recipes TABLE (
        n INT PRIMARY KEY,
        recipe_id BIGINT NOT NULL,
        title NVARCHAR(200) NOT NULL,
        image_url VARCHAR(2048) NULL,
        default_servings INT NOT NULL
    );

    INSERT INTO @Recipes
    SELECT
        ROW_NUMBER() OVER (ORDER BY recipe_id),
        recipe_id, title, image_url, default_servings
    FROM dbo.Recipes
    WHERE status = 'PUBLISHED'
      AND visibility = 'PUBLIC'
      AND default_servings > 0;

    DECLARE @RecipeCount INT = (SELECT COUNT(*) FROM @Recipes);

    DECLARE @Posts TABLE (
        n INT PRIMARY KEY,
        topic_id INT NOT NULL,
        user_id BIGINT NOT NULL,
        title NVARCHAR(200) NOT NULL,
        content NVARCHAR(MAX) NOT NULL,
        post_type VARCHAR(10) NOT NULL,
        recipe_id BIGINT NULL,
        image_url VARCHAR(2048) NULL
    );

    INSERT INTO @Posts
    SELECT
        (t.id - 1) * 5 + v.n,
        t.id,
        u.user_id,
        CONCAT(t.dish, N' · ', v.title),
        v.content,
        v.post_type,
        r.recipe_id,
        r.image_url
    FROM @Topics AS t
    CROSS APPLY (VALUES
        (1, N'Hỏi cách làm', 'QA', t.p1),
        (2, N'Kinh nghiệm chuẩn bị', 'QA', t.p2),
        (3, N'Điều chỉnh theo khẩu vị', 'QA', t.p3),
        (4, N'Mẹo khi làm ở nhà', 'TIPS', t.p4),
        (5, N'Thảo luận thêm', 'QA', t.p5)
    ) AS v(n, title, post_type, content)
    JOIN @Users AS u ON u.n = (t.id - 1) * 5 + v.n
    OUTER APPLY (
        SELECT TOP (1) x.recipe_id, x.image_url
        FROM @Recipes AS x
        WHERE x.title LIKE CONCAT(N'%', t.dish, N'%')
        ORDER BY
            CASE WHEN x.title = t.dish THEN 0 ELSE 1 END,
            CASE WHEN x.image_url LIKE 'https://%' THEN 0 ELSE 1 END,
            x.recipe_id
    ) AS r;

    INSERT INTO dbo.Community_Posts (
        user_id, post_type, related_recipe_id, title, content
    )
    SELECT user_id, post_type, recipe_id, title, content
    FROM @Posts AS s
    WHERE NOT EXISTS (
        SELECT 1 FROM dbo.Community_Posts AS p
        WHERE p.user_id = s.user_id AND p.title = s.title
    );

    DECLARE @PostMap TABLE (n INT PRIMARY KEY, post_id BIGINT NOT NULL);

    INSERT INTO @PostMap
    SELECT s.n, MIN(p.post_id)
    FROM @Posts AS s
    JOIN dbo.Community_Posts AS p
      ON p.user_id = s.user_id AND p.title = s.title
    GROUP BY s.n;

    UPDATE p
    SET related_recipe_id = s.recipe_id
    FROM dbo.Community_Posts AS p
    JOIN @PostMap AS m ON m.post_id = p.post_id
    JOIN @Posts AS s ON s.n = m.n
    WHERE p.related_recipe_id IS NULL AND s.recipe_id IS NOT NULL;

    INSERT INTO dbo.Post_Media (post_id, media_type, media_url, display_order)
    SELECT m.post_id, 'IMAGE', s.image_url, 1
    FROM @PostMap AS m
    JOIN @Posts AS s ON s.n = m.n
    WHERE s.image_url LIKE 'https://%'
      AND NOT EXISTS (
          SELECT 1 FROM dbo.Post_Media AS pm WHERE pm.post_id = m.post_id
      );

    DECLARE @Comments TABLE (
        post_id BIGINT NOT NULL,
        user_id BIGINT NOT NULL,
        liker_id BIGINT NOT NULL,
        content NVARCHAR(300) NOT NULL
    );

    INSERT INTO @Comments
    SELECT m.post_id, u.user_id, liker.user_id, c.content
    FROM @PostMap AS m
    JOIN @Posts AS s ON s.n = m.n
    JOIN @Topics AS t ON t.id = s.topic_id
    CROSS APPLY (VALUES
        (1,t.c1), (2,t.c2), (3,t.c3), (4,t.c4), (5,t.c5), (6,t.c6)
    ) AS c(n, content)
    JOIN @Users AS u ON u.n = 51 + ((m.n + c.n - 2) % 50)
    JOIN @Users AS liker ON liker.n = 1 + ((m.n + c.n) % 50);

    INSERT INTO dbo.Post_Comments (post_id, user_id, content)
    SELECT post_id, user_id, content
    FROM @Comments AS s
    WHERE NOT EXISTS (
        SELECT 1 FROM dbo.Post_Comments AS c
        WHERE c.post_id = s.post_id
          AND c.user_id = s.user_id
          AND c.content = s.content
    );

    INSERT INTO dbo.Comment_Likes (comment_id, user_id)
    SELECT c.comment_id, s.liker_id
    FROM @Comments AS s
    CROSS APPLY (
        SELECT MIN(pc.comment_id) AS comment_id
        FROM dbo.Post_Comments AS pc
        WHERE pc.post_id = s.post_id
          AND pc.user_id = s.user_id
          AND pc.content = s.content
    ) AS c
    WHERE c.comment_id IS NOT NULL
      AND NOT EXISTS (
          SELECT 1 FROM dbo.Comment_Likes AS cl
          WHERE cl.comment_id = c.comment_id AND cl.user_id = s.liker_id
      );

    INSERT INTO dbo.Post_Likes (post_id, user_id)
    SELECT m.post_id, u.user_id
    FROM @PostMap AS m
    CROSS JOIN (VALUES (1),(2),(3),(4)) AS v(n)
    JOIN @Users AS u ON u.n = 51 + ((m.n + v.n + 8) % 50)
    WHERE NOT EXISTS (
        SELECT 1 FROM dbo.Post_Likes AS l
        WHERE l.post_id = m.post_id AND l.user_id = u.user_id
    );

    UPDATE p
    SET like_count = (
        SELECT COUNT(*) FROM dbo.Post_Likes AS l WHERE l.post_id = p.post_id
    )
    FROM dbo.Community_Posts AS p
    JOIN @PostMap AS m ON m.post_id = p.post_id;

    -- Mỗi tài khoản mẫu tương tác với một công thức nếu đã có món công khai.
    DECLARE @Activity TABLE (
        user_id BIGINT PRIMARY KEY,
        recipe_id BIGINT NOT NULL,
        servings INT NOT NULL,
        rating TINYINT NOT NULL
    );

    IF @RecipeCount > 0
    BEGIN
        INSERT INTO @Activity
        SELECT u.user_id, r.recipe_id, r.default_servings, 3 + (u.n % 3)
        FROM @Users AS u
        JOIN @Recipes AS r ON r.n = 1 + ((u.n - 1) % @RecipeCount);
    END;

    INSERT INTO dbo.User_Favorites (user_id, recipe_id)
    SELECT a.user_id, a.recipe_id
    FROM @Activity AS a
    WHERE NOT EXISTS (
        SELECT 1 FROM dbo.User_Favorites AS f WHERE f.user_id = a.user_id
    );

    INSERT INTO dbo.User_Cooked_History (user_id, recipe_id, cooked_at)
    SELECT a.user_id, a.recipe_id, DATEADD(DAY, -2, SYSDATETIME())
    FROM @Activity AS a
    WHERE NOT EXISTS (
        SELECT 1 FROM dbo.User_Cooked_History AS h WHERE h.user_id = a.user_id
    );

    INSERT INTO dbo.Recipe_Reviews (user_id, recipe_id, rating)
    SELECT a.user_id, a.recipe_id, a.rating
    FROM @Activity AS a
    WHERE NOT EXISTS (
        SELECT 1 FROM dbo.Recipe_Reviews AS r WHERE r.user_id = a.user_id
    );

    INSERT INTO dbo.Shopping_Groups (user_id, recipe_id, selected_servings)
    SELECT a.user_id, a.recipe_id, a.servings
    FROM @Activity AS a
    WHERE EXISTS (
        SELECT 1 FROM dbo.Recipe_Ingredients AS ri
        WHERE ri.recipe_id = a.recipe_id AND ri.quantity > 0
    )
      AND NOT EXISTS (
        SELECT 1 FROM dbo.Shopping_Groups AS g WHERE g.user_id = a.user_id
    );

    INSERT INTO dbo.Shopping_Items (
        group_id, ingredient_id, quantity, unit, is_purchased
    )
    SELECT g.group_id, ri.ingredient_id, ri.quantity, ri.unit, 0
    FROM dbo.Shopping_Groups AS g
    JOIN @Users AS u ON u.user_id = g.user_id
    JOIN dbo.Recipe_Ingredients AS ri ON ri.recipe_id = g.recipe_id
    WHERE ri.quantity > 0
      AND NOT EXISTS (
          SELECT 1 FROM dbo.Shopping_Items AS si
          WHERE si.group_id = g.group_id AND si.ingredient_id = ri.ingredient_id
      );

    COMMIT TRANSACTION;

    SELECT
        (SELECT COUNT(*) FROM @Users) AS seed_users,
        (SELECT COUNT(*) FROM @PostMap) AS seed_posts,
        (SELECT COUNT(*) FROM @Comments) AS planned_seed_comments,
        @RecipeCount AS available_public_recipes;

    SELECT
        p.post_id,
        p.title,
        COUNT(c.comment_id) AS comments_in_database
    FROM @PostMap AS m
    JOIN dbo.Community_Posts AS p ON p.post_id = m.post_id
    LEFT JOIN dbo.Post_Comments AS c ON c.post_id = p.post_id
    GROUP BY p.post_id, p.title
    ORDER BY p.post_id;
END TRY
BEGIN CATCH
    IF @@TRANCOUNT > 0
        ROLLBACK TRANSACTION;
    THROW;
END CATCH;
