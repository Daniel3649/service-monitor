# Бизнес-пробер

Отдельное Kotlin/JVM-приложение: через API проверяет создание, изменение и удаление сервиса,
открытие инцидента за 20 секунд и закрытие того же инцидента за 15 секунд.
HTTP-ресурс `/target/<UUID>` имитирует отказ и восстановление; `/metrics` экспортирует результаты в Prometheus,
`/healthz` показывает работоспособность самого пробера.

## Код

В `src/main/kotlin/com/example/servicemonitor/prober/`:

- `Runner.kt` — последовательность бизнес-проверок и уборка своих тестовых сервисов;
- `Api.kt` — HTTP-клиент, таймауты и проверка ответов;
- `Metrics.kt` — счётчики и экспорт метрик с прежними именами и labels;
- `ProbeServer.kt` — управляемый HTTP-ресурс, health и metrics;
- `Config.kt` — переменные окружения и монотонные сроки;
- `Main.kt` — запуск циклов, режим `--once`, завершение по SIGINT/SIGTERM.

Spring Boot и БД для запуска пробера не требуются. Для JSON используется Jackson.
Gradle Wrapper и каталог версий взяты из `backend/`; сборка пробера выполняется отдельно.

## Локальный запуск

Команды выполняются из корня репозитория. Нужен JDK 23 в `JAVA_HOME`.

```bash
make prober-test
./backend/gradlew -p prober installDist
PROBER_API_BASE_URL=http://127.0.0.1:8080 \
PROBER_TARGET_BASE_URL=http://127.0.0.1:9500 \
prober/build/install/service-monitor-business-prober/bin/service-monitor-business-prober --once
```

Адрес `PROBER_TARGET_BASE_URL` должен быть доступен из worker. `--once` выполняет один цикл
и возвращает код 0 при успехе или 1 при ошибке. Без него проверки повторяются до остановки процесса.

## Docker и Kubernetes

```bash
docker build -f prober/Dockerfile -t service-monitor-business-prober:local .
```

Для сборки внутри Minikube используется прежняя команда `make build-prober APP_VERSION=...`.
Helm Deployment сохраняет имя, Service, порт 9500 и настройки сбора метрик.
Подробности сценариев, конфигурации и развёртывания приведены в разделе 9 [отчёта](../Отчёт.md).
