"""Source of the same dashboard for a workstation and Grafana Cloud."""

from itertools import count

UID = "bridge-operations"
CPU = '100 * (1 - avg(rate(node_cpu_seconds_total{#,mode="idle"}[2m])))'
RAM = '100 * (1 - sum(node_memory_MemAvailable_bytes{#}) / sum(node_memory_MemTotal_bytes{#}))'
DISK = '100 * sum(node_filesystem_avail_bytes{#,mountpoint="/"}) / sum(node_filesystem_size_bytes{#,mountpoint="/"})'
LIMITED = 'sum(increase(bridge_rate_limited_total{#}[2m]))'
REQUESTS = 'sum(rate(http_server_requests_seconds_count{#,uri!~"/actuator.*"}[1m]))'
ERRORS = 'sum(increase(http_server_requests_seconds_count{#,status=~"5.."}[5m]))'
UP = 'max(up{#,job="bridge"})'
SITE = 'max(probe_success{#})'
CERT = 'min(probe_ssl_earliest_cert_expiry{#}) - time()'
DB = 'max(bridge_database_up{#})'
RECOGNITION = 'max(bridge_recognition_up{#})'
QUEUE = 'max(bridge_dds_queue{#})'
POOL = 'sum(hikaricp_connections_pending{#})'


def http_traffic(selector, *, per_second=True):
    # Micrometer creates each series on the first request. Its first sample is already
    # positive, so rate/increase alone miss one-off requests. Only assume a zero
    # baseline if Spring was actually being scraped at the start of the window.
    window = "$__rate_interval" if per_second else "5m"
    counter = f'http_server_requests_seconds_count{{#,{selector}}}'
    first = (f'(({counter} unless {counter} offset {window}) '
             f'and on(job,instance) (up{{#,job="bridge"}} offset {window} == 1))')
    if per_second:
        return f'({first} / {window} or rate({counter}[{window}]))'
    return f'({first} or increase({counter}[{window}]))'


API_RPS = 'sum' + http_traffic('uri=~"/api/.*"')
SERVICE_RPS = 'sum' + http_traffic('method="GET",uri=~"/[.]well-known/oauth-protected-resource|/[*][*]"')
ENDPOINT_RPS = 'sum by(method,uri)' + http_traffic('uri!~"/actuator.*"') + ' > 0'
HTTP_ERRORS = 'sum by(status,method,uri,error)' + http_traffic('status=~"[45].."', per_second=False) + ' > 0'


def expression(query, environment):
    return query.replace('#', f'project="bridge",bridge_env="{environment}"')


def availability(metrics, panel_id, position):
    # Different strokes keep coinciding lines visible without changing the 0/1 values.
    checks = [
        ("Сайт", "probe_success{#}", "blue", 6, "solid", None),
        ("Spring Boot", 'up{#,job="bridge"}', "orange", 4, "dash", [14, 8]),
        ("PostgreSQL", "bridge_database_up{#}", "green", 3, "dash", [5, 6]),
        ("Распознавание фото", "bridge_recognition_up{#}", "purple", 2, "dot", [1, 4]),
    ]
    targets = []
    overrides = []
    for ref, (name, metric, color, width, style, dash) in zip("ABCD", checks):
        # Preserve brief failures when zooming out. -1 means the first check is still pending.
        query = f'max(min_over_time({metric}[$__interval])) >= 0'
        targets.append(dict(refId=ref, datasource=metrics, expr=expression(query, "$environment"),
                            legendFormat=name, instant=False, range=True, interval="30s"))
        stroke = dict(fill=style)
        if dash:
            stroke["dash"] = dash
        overrides.append(dict(matcher=dict(id="byFrameRefID", options=ref), properties=[
            dict(id="color", value=dict(mode="fixed", fixedColor=color)),
            dict(id="custom.lineWidth", value=width),
            dict(id="custom.lineStyle", value=stroke)]))
    defaults = dict(unit="short", min=0, max=1, decimals=0,
                    custom=dict(lineInterpolation="stepAfter", spanNulls=False, showPoints="auto"))
    return dict(id=panel_id, type="timeseries", title="История доступности · 1 — доступен, 0 — недоступен",
                description="Минимум за интервал. Пропуск означает отсутствие данных. Нажмите на название в легенде, чтобы выделить один сервис.",
                datasource=metrics, gridPos=dict(x=0, y=position, w=24, h=8), interval="30s",
                targets=targets, fieldConfig=dict(defaults=defaults, overrides=overrides),
                options=dict(tooltip=dict(mode="multi"), legend=dict(displayMode="table", placement="bottom",
                             showLegend=True, calcs=["last", "min"])))


def dashboard(metrics, logs, environments):
    panels = []
    position = 0
    ids = count(1)

    def section(name):
        nonlocal position
        panels.append(dict(type="row", title=name, collapsed=False, id=next(ids),
                           gridPos=dict(x=0, y=position, w=24, h=1)))
        position += 1

    def row(*items, kind="timeseries", panel_ids=None, height=8):
        nonlocal position
        width = 24 // len(items)
        source = logs if kind == "logs" else metrics
        for n, (title, unit, query, legend) in enumerate(items):
            defaults = dict(unit=unit, min=0)
            panels.append(dict(id=panel_ids[n] if panel_ids else next(ids), title=title, type=kind, datasource=source,
                               gridPos=dict(x=n * width, y=position, w=width, h=height),
                               fieldConfig=dict(defaults=defaults, overrides=[]),
                               targets=[dict(refId="A", datasource=source, expr=expression(query, "$environment"),
                                             legendFormat=legend, instant=False, range=True)]))
        position += height
        return panels[-len(items):]

    section("Доступность")
    panels.append(availability(metrics, next(ids), position))
    position += panels[-1]["gridPos"]["h"]
    # Keep existing panel links valid. The old stat panels 3–5 are retired.
    ids = count(6)
    section("Сервер")
    row(("Память контейнеров", "bytes", 'bridge_container_bytes{#} and on(bridge_env) (time() - bridge_containers_sample_time{#} < 180)', "{{service}}"),
        ("CPU контейнеров", "percent", 'bridge_container_cpu_percent{#} and on(bridge_env) (time() - bridge_containers_sample_time{#} < 180)', "{{service}}"),
        ("Перезапуски контейнеров", "short", 'bridge_container_restarts{#} and on(bridge_env) (time() - bridge_containers_sample_time{#} < 180)', "{{service}}"))
    row(("Загрузка CPU", "percent", CPU, "CPU"), ("Занятая память", "percent", RAM, "RAM"),
        ("Свободное место", "percent", DISK, "Диск"),
        ("Занятый swap", "bytes", 'max(node_memory_SwapTotal_bytes{#} - node_memory_SwapFree_bytes{#})', "Swap"))
    row(("Память JVM", "bytes", 'sum by(area)(jvm_memory_used_bytes{#})', "{{area}}"),
        ("Паузы GC", "s", 'sum(rate(jvm_gc_pause_seconds_sum{#}[2m]))', "За секунду"),
        ("Потоки JVM", "short", 'jvm_threads_live_threads{#}', "Потоки"))
    section("Запросы и база данных")
    row(("Открытие главной", "s", "probe_duration_seconds{#}", "HTTP"),
        ("Срок действия сертификата", "s", CERT, "Осталось"))
    api, service = row(("Пользовательский API · RPS", "reqps", API_RPS + " or (0 * (" + UP + " == 1))", "API"),
                       ("Служебные запросы и статика · RPS", "reqps", SERVICE_RPS, "Проверки и статика"),
                       panel_ids=(next(ids), 36))
    api["description"] = "Все запросы с маршрутом /api/…, включая автоматические обращения. Это не число людей."
    service["description"] = ("Проверка Docker и GET /**. В /** вместе с проверкой главной страницы Alloy "
                              "попадают запросы браузеров к статике. UNKNOWN показан отдельно в разбивке.")
    endpoints, = row(("RPS по эндпоинтам", "reqps", ENDPOINT_RPS, "{{method}} {{uri}}"), panel_ids=(37,), height=10)
    endpoints["description"] = "Активные маршруты без /actuator. UNKNOWN означает, что Spring не определил шаблон маршрута."
    for panel in (api, service, endpoints):
        # Alloy scrapes Spring every 15s, irrespective of the Cloud datasource default.
        panel["targets"][0]["interval"] = "15s"
    errors, = row(("Ошибки HTTP за 5 минут", "short", HTTP_ERRORS, "{{status}} · {{method}} {{uri}} · {{error}}"), height=10)
    errors["description"] = "Оценка прироста счётчика по коду, методу, маршруту и исключению. none — исключение не записано."
    for panel in (endpoints, errors):
        panel["fieldConfig"]["defaults"]["custom"] = dict(showPoints="always", pointSize=4, spanNulls=False)
        panel["options"] = dict(tooltip=dict(mode="multi", sort="desc", hideZeros=True),
                                legend=dict(showLegend=True, displayMode="table", placement="bottom",
                                            calcs=["max"], sortBy="Max", sortDesc=True))
    latency = row(*[(f"Задержка p{p}", "s",
                     f"histogram_quantile(0.{p}, sum by(le)(rate(http_server_requests_seconds_bucket{{#}}[5m])))",
                     "Все HTTP-запросы") for p in (95, 99)])
    for panel in latency:
        panel["description"] = ("Оценка за последние 5 минут. 10 с — последняя конечная граница гистограммы. "
                                "Запросы на этой отметке могут длиться значительно дольше.")
    p99 = latency[1]
    without_photos = 'histogram_quantile(0.99, sum by(le)(rate(http_server_requests_seconds_bucket{#,uri!~".*/recognition"}[5m])))'
    p99["targets"].append(dict(refId="B", datasource=metrics, expr=expression(without_photos, "$environment"),
                               legendFormat="Без загрузки фото", instant=False, range=True))
    p99["options"] = dict(tooltip=dict(mode="multi"))
    row(("Соединения WebSocket", "short", 'bridge_websocket_connections{#}', "Соединения"),
        ("Занято соединений БД", "short", 'hikaricp_connections_active{#}', "Активные"),
        ("Ожидание соединения", "short", POOL, "Ожидающие"))
    section("Вход и защита")
    row(("Запросы входа и регистрации за 5 минут", "short",
         'sum by(operation,outcome)(increase(bridge_auth_attempts_total{#}[5m]))', "{{operation}} • {{outcome}}"),
        ("Отклонено лимитами за 5 минут", "short",
         'sum by(operation)(increase(bridge_rate_limited_total{#}[5m]))', "{{operation}}"),
        ("Параллельные проверки пароля", "short", 'bridge_password_busy{#}', "В работе"))
    section("Бридж и Telegram")
    row(("Длительность операций", "s",
         'sum by(operation)(rate(bridge_operation_seconds_sum{#}[5m])) / sum by(operation)(rate(bridge_operation_seconds_count{#}[5m]))', "{{operation}}"),
        ("Очередь DDS", "short", QUEUE, "В очереди"),
        ("Успешное распознавание", "percent",
         '100 * sum(increase(bridge_operation_seconds_count{#,operation="recognition",outcome="success"}[15m])) / sum(increase(bridge_operation_seconds_count{#,operation="recognition"}[15m]))', "За 15 минут"))
    row(("Обезличенные события", "none", "{#}", ""), kind="logs")
    return dict(uid=UID, title="BridgeTournament · Мониторинг", schemaVersion=41, tags=["bridge"],
                refresh="15s", time={"from": "now-30m", "to": "now"}, panels=panels,
                templating={"list": [dict(type="custom", name="environment", label="Окружение",
                    query=",".join(environments), current=dict(text=environments[0], value=environments[0]),
                    options=[dict(text=v, value=v, selected=v == environments[0]) for v in environments])]})
