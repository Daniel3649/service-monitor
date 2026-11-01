ALTER TABLE monitored_services
    ALTER COLUMN check_interval_seconds SET DEFAULT 5;

UPDATE monitored_services
SET check_interval_seconds = 5,
    next_check_at = LEAST(next_check_at, CURRENT_TIMESTAMP),
    updated_at = CURRENT_TIMESTAMP
WHERE check_interval_seconds = 30
  AND (name, url) IN (
      ('Google', 'https://www.google.com/'),
      ('Yandex', 'https://ya.ru/'),
      ('Авто ру', 'https://auto.ru/')
  );
