INSERT INTO contents (
    title,
    description,
    category,
    image_url,
    runtime,
    provider,
    external_id,
    release_date,
    popularity,
    created_at,
    updated_at
)
SELECT
    '테스트 영화' || i AS title,
    '테스트 영화' || i || '의 줄거리입니다.' AS description,
    CASE
        WHEN random() < 0.5 THEN 'MOVIE'
        ELSE 'TV'
        END AS category,
    'https://example.com/image.jpg' AS image_url,
    120 AS runtime,
    'TMDB' AS provider,
    'PERF-' || i AS external_id,
    CASE
        WHEN random() < 0.05 THEN NULL
        ELSE DATE '2026-01-01' - floor(random() * 3650)::int
END AS release_date,
    5.0 AS popularity,
    CURRENT_TIMESTAMP AS created_at,
    CURRENT_TIMESTAMP AS updated_at
FROM generate_series(11, 999960) AS t(i);