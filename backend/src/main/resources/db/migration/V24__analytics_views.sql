-- 管理员自由分析（Text-to-SQL）只读视图
-- 只暴露聚合/分析所需字段，不包含 password、email、phone、openid、token 等敏感列；
-- 模型只能查询以下视图，业务表由 SQL 守卫拦截。

CREATE OR REPLACE VIEW v_analytics_borrow AS
SELECT b.id                AS borrow_id,
       b.borrow_no         AS borrow_no,
       b.apply_time        AS apply_time,
       b.borrow_time       AS borrow_time,
       b.due_time          AS due_time,
       b.return_time       AS return_time,
       b.status            AS status,
       b.renew_count       AS renew_count,
       b.user_id           AS user_id,
       u.user_type         AS user_type,
       u.real_name         AS reader_name,
       u.department        AS department,
       u.class_name        AS class_name,
       u.grade             AS grade,
       u.major             AS major,
       b.book_id           AS book_id,
       b.book_title        AS book_title,
       bk.author           AS author,
       bk.category_id      AS category_id,
       c.category_name     AS category_name,
       c.parent_id         AS category_parent_id,
       c.level             AS category_level,
       bk.publisher        AS publisher,
       bk.status           AS book_status
FROM borrows b
JOIN users u ON u.id = b.user_id
JOIN books bk ON bk.id = b.book_id
LEFT JOIN categories c ON c.id = bk.category_id;

CREATE OR REPLACE VIEW v_analytics_fine AS
SELECT f.id                AS fine_id,
       f.borrow_no         AS borrow_no,
       f.amount            AS amount,
       f.days_overdue      AS days_overdue,
       f.reason            AS reason,
       f.status            AS status,
       f.paid_time         AS paid_time,
       f.create_time       AS create_time,
       u.id                AS user_id,
       u.user_type         AS user_type,
       u.real_name         AS reader_name,
       u.department        AS department,
       u.class_name        AS class_name,
       bk.id               AS book_id,
       f.book_title        AS book_title,
       bk.category_id      AS category_id,
       c.category_name     AS category_name
FROM fines f
LEFT JOIN users u ON u.id = f.user_id
LEFT JOIN borrows b ON b.id = f.borrow_record_id
LEFT JOIN books bk ON bk.id = b.book_id
LEFT JOIN categories c ON c.id = bk.category_id;

CREATE OR REPLACE VIEW v_analytics_book AS
SELECT b.id                AS book_id,
       b.title             AS title,
       b.author            AS author,
       b.publisher         AS publisher,
       b.isbn              AS isbn,
       b.category_id       AS category_id,
       c.category_name     AS category_name,
       c.parent_id         AS category_parent_id,
       b.total_count       AS total_count,
       b.available_count   AS available_count,
       (b.total_count - b.available_count) AS borrowed_count,
       b.status            AS status,
       b.create_time       AS create_time
FROM books b
LEFT JOIN categories c ON c.id = b.category_id;

CREATE OR REPLACE VIEW v_analytics_reader AS
SELECT u.id            AS user_id,
       u.user_type     AS user_type,
       u.department    AS department,
       u.class_name    AS class_name,
       u.grade         AS grade,
       u.major         AS major,
       u.status        AS status,
       u.create_time   AS create_time
FROM users u
WHERE u.user_type IN (1, 2);

CREATE OR REPLACE VIEW v_analytics_category AS
SELECT c.id             AS category_id,
       c.parent_id      AS parent_id,
       c.category_name  AS category_name,
       c.level          AS level,
       c.status         AS status
FROM categories c;
