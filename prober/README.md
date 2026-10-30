# Бизнес-пробер

Отдельное Kotlin/JVM-приложение: через API проверяет создание, изменение и удаление сервиса,
открытие инцидента за 20 секунд и закрытие того же инцидента за 15 секунд.
HTTP-ресурс `/target/<UUID>` имитирует отказ и восстановление; `/metrics` экспортирует результаты в Prometheus,
`/healthz` показывает работоспособность самого пробера.

## Код

В `src/main/kotlin/com/example/servicemonitor/prober/`:

- `BusinessProbe.kt` — шаги CRUD, жизненный цикл инцидента и уборка тестовых сервисов;
- `ServiceMonitorApi.kt` — типизированные операции API и модели сервисов/инцидентов;
- `HttpServiceMonitorApi.kt` — HTTP-запросы и строгая проверка JSON;
- `ProbeScenario.kt` — названия сценариев, исходы и однократная запись результата;
- `ProbeMetrics.kt` — пять семейств метрик: исходы, пропуски и свежесть результатов;
- `ControlledTarget.kt`, `ProbeHttpServer.kt` — состояние тестового ресурса и HTTP endpoints;
- `ProberConfig.kt`, `Deadline.kt` — настройки и монотонные сроки;
- `Main.kt`, `ProbeLogger.kt` — запуск циклов, завершение процесса и JSON-логи.

Сценарии используют Kotlin-модели и методы `createService`, `getService`, `listIncidents`.
JSON разбирается только в HTTP-клиенте. Вложенность основного сценария уменьшена ранними выходами:
неудачная предпосылка явно пропускает зависимые шаги. Длительность шагов остаётся в логах;
отдельные histogram, счётчики попыток и дублирующие timestamps пробера для задания не нужны.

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
