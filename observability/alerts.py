"""Grafana-managed rules. Route directly, without modifying an existing notification policy tree."""
import dashboard as d


def rules(env):
    if env == "lab":
        return [
            ("limit", "Сработало ограничение запросов", d.LIMITED, "gt", 3, "0s"),
            ("load", "Повышенная нагрузка на тестовый сервер", d.REQUESTS, "gt", 6, "0s"),
        ]
    limits = [
        ("db", "Нет соединения с PostgreSQL", d.DB, "lt", 1, "1m"),
        ("recognition", "Сервис распознавания недоступен", d.RECOGNITION, "lt", 1, "2m"),
        ("pool", "Приложение ожидает соединений с БД", d.POOL, "gt", 0, "1m"),
        ("dds", "Очередь DDS растёт", d.QUEUE, "gt", 8, "1m"),
        ("errors", "Ошибки HTTP 5xx", d.ERRORS, "gt", 5, "0s"),
        ("limit", "Много отклонённых запросов за 2 минуты", d.LIMITED, "gt", 20, "0s"),
        ("cpu", "Загрузка CPU выше 90%", d.CPU, "gt", 90, "3m"),
        ("memory", "Свободно менее 10% памяти", d.RAM, "gt", 90, "3m"),
        ("disk", "Свободно менее 10% диска", d.DISK, "lt", 10, "3m"),
    ]
    if env == "prod":
        limits.append(("website", "Сайт недоступен по HTTPS", d.SITE, "lt", 1, "2m"))
        limits.append(("certificate", "Сертификат истекает в течение суток", d.CERT, "lt", 86400, "5m"))
        limits.append(("app", "Нет ответа от сервера или Alloy", d.UP + " or vector(0)", "lt", 1, "2m"))
    return limits


def rule(env, spec, source, folder, receiver):
    key, name, query, comparator, threshold, duration = spec
    metric = dict(refId="A", datasource=source, expr=d.expression(query, env), instant=True, range=False,
                  intervalMs=15000, maxDataPoints=1000)
    condition = dict(refId="B", type="threshold", expression="A", datasource=dict(type="__expr__", uid="__expr__"),
                     conditions=[dict(evaluator=dict(type=comparator, params=[threshold]), operator={"type": "and"},
                                      query={"params": ["B"]}, reducer=dict(type="last", params=[]), type="query")])
    result = dict(uid=f"bridge-{env}-{key}", title=f"[{env.upper()}] {name}", folderUID=folder,
                  ruleGroup=f"bridge-{env}", condition="B", noDataState="OK", execErrState="Error",
                  labels={"project": "bridge", "bridge_env": env}, annotations={"summary": name},
                  data=[dict(refId="A", relativeTimeRange={"from": 600, "to": 0}, datasourceUid=source["uid"], model=metric),
                        dict(refId="B", relativeTimeRange={"from": 0, "to": 0}, datasourceUid="__expr__", model=condition)])
    result["for"] = duration
    if receiver:
        result["notification_settings"] = {"receiver": receiver}
    return result
