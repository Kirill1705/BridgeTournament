"""Source of the same dashboard for a workstation and Grafana Cloud."""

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


def expression(query, environment):
    return query.replace('#', f'project="bridge",bridge_env="{environment}"')


def dashboard(metrics, logs, environments):
    panels = []
    position = 0

    def section(name):
        nonlocal position
        panels.append(dict(type="row", title=name, collapsed=False, id=len(panels) + 1,
                           gridPos=dict(x=0, y=position, w=24, h=1)))
        position += 1

    def row(*items, kind="timeseries"):
        nonlocal position
        width = 24 // len(items)
        height = 4 if kind == "stat" else 8
        source = logs if kind == "logs" else metrics
        for n, (title, unit, query, legend) in enumerate(items):
            defaults = dict(unit=unit, min=0)
            if kind == "stat":
                defaults.update(thresholds={"mode": "absolute", "steps": [
                    {"color": "red", "value": None}, {"color": "green", "value": 1}]},
                    color={"mode": "thresholds"}, mappings=[{"type": "value", "options": {
                        "0": {"text": "Недоступен"}, "1": {"text": "Доступен"}, "-1": {"text": "Проверка"}}}])
            panels.append(dict(id=len(panels) + 1, title=title, type=kind, datasource=source,
                               gridPos=dict(x=n * width, y=position, w=width, h=height),
                               fieldConfig=dict(defaults=defaults, overrides=[]),
                               targets=[dict(refId="A", datasource=source, expr=expression(query, "$environment"),
                                             legendFormat=legend, instant=kind == "stat", range=kind != "stat")]))
        position += height

    section("Доступность")
    row(("Сайт", "none", SITE, "Сайт"), ("Spring Boot", "none", UP, "Сервер"), ("PostgreSQL", "none", DB, "База"),
        ("Распознавание фото", "none", RECOGNITION, "Модель"), kind="stat")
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
    row(("Запросы в секунду", "reqps", REQUESTS, "HTTP"),
        ("Ошибки HTTP за 5 минут", "short",
         'sum by(status)(increase(http_server_requests_seconds_count{#,status=~"[45].."}[5m]))', "{{status}}"))
    row(*[(f"Задержка p{p}", "s", f"histogram_quantile(0.{p}, sum by(le)(rate(http_server_requests_seconds_bucket{{#}}[5m])))", f"p{p}") for p in (95, 99)])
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
