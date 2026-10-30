package com.example.servicemonitor.dashboard

class BusinessSloDashboard(private val queries: SloQueries) {
    fun build(): Dashboard {
        val panels = PanelFactory(queries)
        return Dashboard(panels = buildList {
            add(panels.explanation(
                title = "Service Monitor · бизнес-SLI / SLO / SLA",
                content = "**SLO:** ≥99% за последние 5 минут. **SLA:** ≥95% хороших минут за скользящий час.\n\n" +
                    "Первые три графика используют бизнес-метрики приложения из предыдущего задания. " +
                    "Следующие три — независимые проверки пробера, на которых основан SLA. " +
                    "До накопления около 65 минут истории статус SLA не определён. Пустой SLI означает отсутствие событий.",
            ))
            addAll(statusPanels(panels))

            add(panels.section("Бизнес-SLI приложения · метрики из предыдущего задания", top = 8))
            addAll(applicationSliPanels(panels))

            add(panels.section("Независимые проверки пробера · основание SLA", top = 17))
            addAll(probeSliPanels(panels))

            add(panels.section("SLA и исходные бизнес-метрики", top = 26))
            addAll(summaryPanels(panels))
        })
    }

    private fun statusPanels(panels: PanelFactory): List<Panel> = listOf(
        panels.status(
            title = "История часа", output = "report_ready", left = 0,
            failureText = "Накопление истории", successText = "Полный час",
            description = "Час оценок и 5 минут для первого окна SLI",
        ),
        panels.status(
            title = "Данные пробера", output = "coverage", left = 8,
            failureText = "Нет свежих данных", successText = "Данные свежие",
            description = "Проверяются scrape, независимые чтения API и свежесть всех пяти бизнес-сценариев",
        ),
        panels.status(
            title = "Статус SLA", output = "sla_met", left = 16,
            failureText = "Нарушен", successText = "Выполнен", noDataText = "Нужна история",
            description = "SLA ≥95% хороших минут за час. До полного периода итог не определяется",
        ),
    )

    private fun applicationSliPanels(panels: PanelFactory): List<Panel> = listOf(
        panels.businessSli(
            title = "Успешные операции с сервисами", output = "app_crud", left = 0, top = 9,
            description = "Успехи / (успехи + технические сбои). Ошибки валидации, дубли и отсутствующий сервис исключены",
        ),
        panels.businessSli(
            title = "Своевременные открытия", output = "app_open", left = 8, top = 9,
            description = "От первой проверки серии FAILURE до commit. Неизвестное начало не считается успехом",
        ),
        panels.businessSli(
            title = "Своевременные закрытия", output = "app_resolve", left = 16, top = 9,
            description = "От первой проверки серии SUCCESS до commit. not_required исключён",
        ),
    )

    private fun probeSliPanels(panels: PanelFactory): List<Panel> = listOf(
        panels.businessSli(
            title = "CRUD через API", output = "probe_crud", left = 0, top = 18,
            description = "Создание, изменение и удаление с подтверждающим чтением. Срок каждого сценария — 5 секунд",
        ),
        panels.businessSli(
            title = "Открытие инцидента ≤20 с", output = "probe_open", left = 8, top = 18,
            description = "От HTTP 503 на тестовом ресурсе до DOWN и открытого инцидента",
        ),
        panels.businessSli(
            title = "Закрытие инцидента ≤15 с", output = "probe_resolve", left = 16, top = 18,
            description = "От HTTP 200 до UP и закрытия того же инцидента. Позднее завершение сохраняет timeout",
        ),
    )

    private fun summaryPanels(panels: PanelFactory): List<Panel> = listOf(
        panels.percentageChart(
            title = "SLA за час · цель ≥95%", output = "report_sla_pct and (report_ready == 1)", legend = "SLA, %",
            left = 0, top = 27, width = 12, targetPercent = 95, noDataText = "Нужна история",
            description = "Доля хороших минут за скользящий час. До полного периода итог не определяется",
        ),
        panels.counters(
            title = "Операции с сервисами за 5 минут", queries = queries.serviceOperationCounters(),
            left = 12, top = 27, width = 6, redSeriesPattern = ".*сбой",
        ),
        panels.counters(
            title = "Инциденты за 5 минут", queries = queries.incidentCounters(),
            left = 18, top = 27, width = 6,
        ),
    )
}
