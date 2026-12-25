# Мониторинг BridgeTournament

## Локальный запуск

Нужны Linux с Docker Compose, Python 3, JDK 25 и зависимости [сайта](../src/web/README.md).
Конфигурации лежат в `.run`. Обычный **BridgeTournament Web** сохраняет прежний запуск.
Для мониторинга выберите одну из конфигураций ниже.

| Конфигурация IDEA | Команда | Что запускает |
| --- | --- | --- |
| BridgeTournament Observability | `bash scripts/observability.sh web` | Сайт, локальную Grafana, Prometheus, Loki и Alloy |
| BridgeTournament Antibot Test | `bash scripts/observability.sh antibot` | Изолированную регистрацию, отказ с HTTP 429 и проверку сохранённой сессии |
| BridgeTournament Load Test | `bash scripts/observability.sh load` | Нагрузку на API сессии до восьми виртуальных клиентов в течение 40 секунд |
| BridgeTournament Grafana Cloud | `bash scripts/observability.sh cloud` | Сайт и отправку метрик и обезличенных событий в настроенный стек Cloud |
| Только локальные дашборды | `bash scripts/observability.sh local` | Локальный мониторинг без запуска сайта |
| Остановка | `bash scripts/observability.sh stop` | Останавливает мониторинг и стенд, сохраняет историю в томах Docker |

Откройте [локальную Grafana](http://127.0.0.1:3300/d/bridge-operations/overview).
Логин `admin`, пароль хранится в `LOCAL_GRAFANA_PASSWORD` файла `.env.observability`
в корне проекта. При первом запуске скрипт создаёт файл из [.env.example](.env.example)
и генерирует пароль. Сохраните файл, пароль в существующей базе Grafana не меняется при его замене.
В дашборде «BridgeTournament · Мониторинг» выберите окружение `dev` для сайта из IDEA,
`lab` для k6 или `prod` для VPS в Grafana Cloud. В тестовом стенде Telegram приложения,
тяжёлые расчёты и распознавание отключены. У соответствующих панелей может не быть данных.

Стенд поднимает свой экземпляр приложения и PostgreSQL в tmpfs. У k6 одна внутренняя
сеть, адрес тестового приложения задан в сценариях. Параллельно два сценария запускать
нельзя, они используют один стенд. Перед проверкой скрипт собирает исходные значения
счётчиков, после неё оставляет время на сбор метрик и удаляет временные контейнеры.
Историю можно посмотреть, выбрав период теста. Проверка нагрузки имитирует всплеск запросов
с низким порогом алерта. Она не измеряет предел производительности VPS.

## Алерты

Для личных сообщений один раз откройте чат с отдельным техническим ботом и отправьте
`/start`. Укажите `ALERT_TELEGRAM_BOT_TOKEN` и числовой `ALERT_TELEGRAM_CHAT_ID`
в `.env.observability`. Повторите запуск мониторинга для обновления получателя.
В локальном режиме без этих настроек состояния видны в Grafana. Для отключения уже созданной
интеграции измените правила и получателя в Grafana. Удаление строк из файла его не отзывает.

В разделе Alerting откройте Alert rules и папку BridgeTournament. Имена правил начинаются
с окружения. В стенде срабатывают два отдельных правила для отказов и нагрузки.
Состояния проверяются периодически, сообщения о срабатывании и восстановлении могут
приходить с задержкой в несколько минут. В prod проверяются также доступность сайта,
срок действия сертификата и пропадание телеметрии. Контроль HTTPS выполняет Alloy
с хоста приложения. Пропадание данных контролирует Grafana Cloud. Проверка сайта
из другой сети дополнительно выполняется при деплое из GitHub Actions.

## Подключение Grafana Cloud

1. Укажите адрес стека в `GRAFANA_URL` в формате `https://<stack>.grafana.net`.
2. В стеке создайте [сервисную учётную запись](https://grafana.com/docs/grafana/latest/administration/service-accounts/)
   с ролями `Data sources:Reader`, `Folders:Creator`, `Dashboards:Creator`
   и `Alerting:Write via Provisioning API`. Последняя роль позволяет управлять
   правилами и уведомлениями во всём стеке. Вставьте токен в `GRAFANA_SERVICE_TOKEN`. Команда
   `python3 -B observability/discover.py` заполняет доступные адреса и числовые ID.
   Среди нескольких источников скрипт выбирает `grafanacloud-prom` и `grafanacloud-logs`.
   Свои источники можно задать через `GRAFANA_PROMETHEUS_UID` и `GRAFANA_LOKI_UID`.
3. Недостающие значения возьмите из Cloud Portal → стек → Prometheus / Loki → Details.
   Для Prometheus задайте `GRAFANA_METRICS_URL` с путём `/api/prom/push` и
   `GRAFANA_METRICS_USER`. Для Loki задайте `GRAFANA_LOGS_URL` с путём
   `/loki/api/v1/push` и `GRAFANA_LOGS_USER`. Адреса `*.internal.grafana.net` из API
   служат для связи внутри Grafana Cloud. Скрипт пропустит их при заполнении файла.
4. Создайте [Cloud Access Policy](https://grafana.com/docs/grafana-cloud/security-and-account-management/authentication-and-permissions/access-policies/)
   только для этого стека с правами `metrics:write` и `logs:write`. Её токен
   запишите в `GRAFANA_WRITE_TOKEN`. Он нужен только для отправки телеметрии.
5. Запустите **BridgeTournament Grafana Cloud**. Скрипт создаст папку, дашборд,
   получателя и правила dev через API, выведет ссылку и запустит Alloy. Для прямой
   доставки уведомлений ключ технического бота и ID получателя сохранятся в Grafana Cloud.
   Используйте отдельного бота. Реальные пароли, токены и ID чатов в репозиторий не добавляйте.

## VPS и CD

При полном деплое приложение слушает HTTP 9091 внутри сети Compose.
На публичном HTTPS-порту метрики недоступны. Локально порт Actuator привязан к loopback.
Внешний агент получает только отобранные ряды и отдельный журнал `events.log` с названиями
операций, результатами и временем. Основной лог приложения остаётся на хосте.

Для первого релиза создайте контакт `bridge-technical` по шагу 5. В GitHub откройте
Settings → Environments → `production`. В Deployment branches and tags разрешите
только ветку `main`. Для CD выпустите отдельные ключи с теми же ролями и правами,
что в шагах 2 и 4.

| Где хранить | Имена | Назначение |
| --- | --- | --- |
| Environment secrets | `GRAFANA_SERVICE_TOKEN` | Синхронизация дашборда и правил из Actions |
| Environment secrets | `GRAFANA_WRITE_TOKEN` | Запись метрик и журналов с VPS |
| Environment variables | `GRAFANA_URL`, `GRAFANA_PROMETHEUS_UID`, `GRAFANA_LOKI_UID` | Стек и его источники данных |
| Environment variables | `GRAFANA_METRICS_URL`, `GRAFANA_METRICS_USER`, `GRAFANA_LOGS_URL`, `GRAFANA_LOGS_USER` | Публичные адреса записи и числовые ID |

CD передаёт четыре параметра записи и ключ Alloy через stdin SSH. Скрипт проверяет
их до публикации и атомарно обновляет `/opt/bridge-tournament/.env.observability`
с правами 600. Сервисный ключ остаётся в Actions, ключ технического бота хранится
в Grafana. Для замены ключей обновите секреты окружения и выполните деплой до
истечения старых ключей. После успешной проверки отзовите прежние ключи.

На VPS с systemd для сбора статистики Docker установите таймер один раз
из каталога `observability` от root. Он запускает `containers.py` от имени
`bridge-deploy` раз в минуту после установки файлов мониторинга.

```sh
install -m 644 bridge-container-stats.service bridge-container-stats.timer /etc/systemd/system/
systemctl daemon-reload
systemctl enable --now bridge-container-stats.timer
systemctl list-timers bridge-container-stats.timer
```

Для стандартной установки CD проверяет активность таймера. Если таймера нет,
CD использует crontab пользователя деплоя при наличии cron. Используйте один
планировщик. Данные в `observability/stats/containers.prom` старше трёх минут
скрываются. У Alloy нет доступа к Docker socket.

Каталог `/var/lib/alloy` принадлежит пользователю образа с UID и GID 473.
Контейнер запускается с этими правами. Compose ждёт ответа HTTP 200 от
`/-/ready` внутри контейнера. При смене образа проверьте владельца тома.

После проверки HTTPS команда `python3 -B observability/provision.py --cloud --sync-only --verify-prod`
ждёт новую успешную проверку `up{project="bridge",job="bridge",bridge_env="prod"}`.
Затем она обновляет [дашборд](dashboard.py) и [правила](alerts.py) dev и prod
с существующим получателем `bridge-technical`. Правки по тем же UID заменяются.
Если телеметрия не поступает, шаг завершается ошибкой, опубликованный сайт продолжает
работать. На VPS проверьте журнал командой `docker logs --tail 50 bridge-telemetry-alloy-1`.
