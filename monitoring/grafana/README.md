# Генератор dashboard на Kotlin

Генератор создаёт `service-monitor-business-slo.json`, который Grafana загружает через Helm provisioning.
Он использует те же Kotlin 2.1.21, Java 23 и Gradle Wrapper, что и приложение.

## Где менять dashboard

Код находится в `src/main/kotlin/com/example/servicemonitor/dashboard/`:

| Файл | Что в нём находится |
| --- | --- |
| `BusinessSloDashboard.kt` | Состав dashboard: названия, описания, показатели и расположение панелей. Четыре группы: сводка, SLI приложения, SLI пробера, SLA и счётчики |
| `PanelFactory.kt` | Общие настройки графиков и индикаторов: единицы, цвета, пороги, подписи для отсутствующих данных |
| `SloQueries.kt` | Запросы из `../business-slo.metricsql` и запросы исходных бизнес-счётчиков |
| `GrafanaModels.kt` | Kotlin-классы, соответствующие JSON-формату Grafana |
| `DashboardJson.kt`, `Main.kt` | Сериализация и запись JSON-файла |

Для изменения заголовка, показателя или расположения начните с `BusinessSloDashboard.kt`.
Аргумент `output` выбирает результат из общих MetricsQL-определений, например `app_crud` или `probe_open`.
`left` и `top` задают положение, `width` — ширину панели. Сетка Grafana содержит 24 колонки.
Методы `businessSli`, `percentageChart`, `counters` и `status` задают нужное оформление.

## Генерация и тесты

Команды выполняются из корня репозитория. Нужен JDK 23 в `JAVA_HOME`:

```bash
make grafana-dashboard
make grafana-dashboard-test
make grafana-template
```

Первая команда пересобирает JSON. Вторая запускает JUnit-тесты соответствия JSON исходникам,
формул, порогов, обработки отсутствующих данных и расположения панелей.
Третья проверяет рендер Helm chart вместе с JSON.

После изменения `BusinessSloDashboard.kt`, оформления или `business-slo.metricsql` пересоберите JSON и выполните тесты.
Готовый JSON хранится в Git. Его можно развернуть командой `make grafana-deploy` без запуска генератора и JDK.

Интеграционная проверка с отдельными Grafana и VictoriaMetrics остаётся в `../tests/grafana-integration.test.mjs`.
Она запускается через `make grafana-integration-test` с `GRAFANA_TEST_URL` и `GRAFANA_TEST_VM_URL`;
для неё нужен Node.js 24. Используйте отдельную тестовую VictoriaMetrics: проверка импортирует синтетические данные.
