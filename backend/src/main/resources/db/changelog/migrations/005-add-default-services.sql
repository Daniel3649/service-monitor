INSERT INTO monitored_services (
    name,
    url,
    expected_status_code,
    check_interval_seconds,
    timeout_ms,
    max_response_time_ms
)
VALUES
    ('Google', 'https://www.google.com/', 200, 30, 5000, 1000),
    ('Yandex', 'https://ya.ru/', 200, 30, 5000, 1000),
    ('Авто ру', 'https://auto.ru/', 200, 30, 5000, 1000)
ON CONFLICT DO NOTHING;
