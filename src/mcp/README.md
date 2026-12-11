# Локальный запуск MCP

Подготовьте PostgreSQL и переменные бота как для обычного локального запуска.
Если бот с этим токеном уже запущен в IDEA, остановите его перед запуском
пилота. Задача запускает и Telegram, и MCP в одном процессе.

```sh
set -a
source .env
set +a
./gradlew bootRunMcp
```

В IDEA выберите конфигурацию **BridgeTournament Bot + MCP**. Она загружает
переменные из `.env` и запускает `bootRunMcp`. По умолчанию сервер слушает
только `127.0.0.1:8082`.
MCP находится в отдельном Gradle source set. Релиз для VPS собирается через
`bootMcpJar`, обычный `bootJar` остаётся доступен для запуска бота.

## Локальный HTTPS

В IDEA выберите **BridgeTournament Bot + MCP HTTPS**. Из терминала тот же запуск
выполняет `bash scripts/run-mcp-https.sh`. Нужен OpenSSL. При первом запуске
скрипт создаёт локальный сертификат и CA в `.local/mcp-tls/`, затем поднимает
тот же профиль `mcp-https`, который использует VPS. Адрес MCP по умолчанию —
`https://127.0.0.1:8443/mcp`. Порт можно задать через `MCP_HTTPS_PORT`,
отдельный файл переменных — через `MCP_HTTPS_ENV_FILE`.

Проверка TLS и адреса OAuth-сервера с локальным CA:

```sh
curl --fail --cacert .local/mcp-tls/ca.pem \
  https://127.0.0.1:8443/.well-known/oauth-authorization-server
```

Для MCP Inspector передайте ему CA через
`NODE_EXTRA_CA_CERTS="$PWD/.local/mcp-tls/ca.pem"` и используйте HTTPS-адрес.
Для OAuth-входа из браузера добавьте `ca.pem` в список доверенных сертификатов
тестового браузера. По истечении срока сертификата переместите каталог
`.local/mcp-tls/` и повторите запуск, затем обновите доверенный CA в клиенте.

## Доступ к VPS без домена

После штатного деплоя адрес клиента выглядит как `https://VPS_IP/mcp`.
GitHub Actions определяет публичный IPv4 из `VPS_HOST`, а деплой сохраняет этот
адрес в `current/mcp-public.env` для Compose. Входящие `80` и `443` должны быть
доступны для проверки Let’s Encrypt и для самого MCP.

Certbot получает доверенный сертификат на IP через `80` и автоматически продлевает
его на VPS. Приложение получает только TLS-файлы из отдельного тома для чтения.
Spring Boot принимает HTTPS на `8443` внутри контейнера, а Compose публикует его
на `443`. Если клиент подключался через локальный адрес, для нового HTTPS-адреса
потребуется подтвердить доступ заново.

## Подключение

Поддерживается Streamable HTTP и стандартный OAuth Authorization Code с PKCE.
Зарегистрированный клиент по умолчанию настроен для CLI MCP Inspector.
В другом терминале запустите команду:

```sh
npx @modelcontextprotocol/inspector --cli http://127.0.0.1:8082/mcp \
  --transport http --client-id bridge-mcp-pilot --method tools/list
```

1. На странице входа укажите свой Telegram `@username` и нажмите «Прислать запрос в Telegram». Также доступна ссылка «Продолжить в Telegram».
2. В личном чате с ботом выберите «Разрешить» или «Отклонить». Оставьте вкладку входа открытой. Она завершит подключение в фоне.

Клиент, который может формировать URL авторизации, может передать Telegram
имя пользователя параметром `login_hint=@username`. Страница сама подставит
имя и запросит сообщение. Судье достаточно нажать кнопку в Telegram.
Для отправки сообщения пользователь должен быть уже зарегистрирован в боте
и иметь доступный личный чат. Клиенты без поддержки `login_hint` могут
использовать поле на странице или переход по ссылке в Telegram.

Для другого клиента с заранее зарегистрированным OAuth client ID и без
client secret задайте `MCP_CLIENT_ID`, отображаемое имя `MCP_CLIENT_NAME` и
точный callback клиента в `MCP_REDIRECT_URIS`. Несколько адресов указываются
через запятую. Если меняете порт, согласуйте `MCP_PORT`, `MCP_ISSUER` и адрес
MCP в клиенте. Автоматическую регистрацию клиентов пилот не поддерживает.

Доступ привязывается к подтверждённому Telegram ID. OAuth-токен доступа бессрочный,
а его хеш хранится в PostgreSQL. После перезапуска клиент продолжит работать с
сохранённым токеном при том же адресе MCP и идентификаторе OAuth-клиента.

Время ожидания согласия задаётся в `MCP_LOGIN_TIMEOUT` (по умолчанию час) и
одновременно определяет срок браузерной сессии. Незавершённое подключение при
перезапуске нужно начать заново.

## Разрешения и подтверждение

По умолчанию клиент получает `bridge:read`. Для записи OAuth-клиент запрашивает
`scope=bridge:read bridge:write`. Сообщение в Telegram покажет, что подключение
разрешает изменения. Каждый вызов использует профиль, подтверждённый при входе.
Права игрока или судьи проверяются для запрошенного турнира.

Для записи, которая меняет опубликованные результаты, удаляет данные или меняет
состав и этап турнира, сначала вызовите `preview_change(operation, arguments)`.
Передайте полученный `confirmation_token` в `request_change_confirmation`.
После нажатия «Подтвердить» в Telegram вызовите исходную операцию записи с теми же
аргументами и этим токеном. Состояние можно проверить через `get_change_confirmation`.
Если затронутые данные изменились, сервер вернёт `PREVIEW_STALE`.

В личных настройках Telegram (`/settings`) есть переключатель «Подтверждать
изменения агента MCP». По умолчанию он включён. Если его выключить, операции
с правом записи можно выполнять без отдельной кнопки в Telegram. Значение
видно в `get_my_settings`, а переключается оно через `/settings`.

Для обычных сетевых повторов операции записи поддерживают `idempotency_key`.
После успешной записи повтор с тем же ключом и аргументами возвращает её итог.
Подтверждения, загруженные файлы и статусы фоновых задач хранятся в памяти процесса.
Токен подтверждения действует 30 минут. Журнал событий турнира сохраняется в
PostgreSQL и начинает заполняться после применения миграции.

## Инструменты чтения

| Инструмент | Аргументы |
|---|---|
| `get_my_context`, `get_my_last_entry`, `get_my_settings` | Без аргументов |
| `list_registration_tournaments` | `limit?`, `cursor?` |
| `get_tournament_context`, `get_registration_options`, `get_next_round` | `tournament_id` |
| `search_players` | `query`, `by` (`surname` или `telegram_username`), `tournament_id?`, `limit?`, `cursor?` |
| `list_tournament_participants` | `tournament_id`, `kind?`, `limit?`, `cursor?` |
| `get_team_registration_options` | `tournament_id`, `as_role` |
| `get_tournament_readiness` | `tournament_id`, `transition` |
| `get_movement_card` | `tournament_id`, `pair_id?` |
| `get_tournament_schedule` | `tournament_id`, `format?`. Для судьи |
| `list_movement_templates` | `tournament_id`, `board_count`. Общие шаблоны и личные шаблоны судей турнира |
| `find_scheduled_meetings` | `tournament_id`, `ns_pair_id`, `ew_pair_id` |
| `list_tournament_boards` | `tournament_id`, `board_numbers?`, `status?`, `limit?`, `cursor?` |
| `get_entry_options` | `tournament_id`, `board_number`, `as_role`, `first_pair_id?` |
| `list_pending_confirmations` | `tournament_id`, `scope`, `board_number?`, `limit?`, `cursor?` |
| `get_board_protocol` | `board_ref`, `format?` |
| `get_pair_results` | `tournament_id`, `scoring?`, `pair_id?`, `format?`, `limit?`, `cursor?` |
| `get_team_results` | `tournament_id`, `scoring?`, `team_id?`, `opponent_team_id?`, `format?`, `limit?`, `cursor?` |
| `diagnose_team_board` | `tournament_id`, `board_number`, `team_id?`, `opponent_team_id?` |
| `get_board_deal` | `board_ref`, `direction?`, `include_cards?` |
| `get_job_status` | `job_id` |
| `list_tournament_events` | `tournament_id`, `board_number?`, `entry_id?`, `kind?`, `since?`, `limit?`, `cursor?` |
| `preview_change`, `get_change_confirmation` | `operation` и `arguments` либо `confirmation_token` |

Первые три инструмента `list_my_tournaments`, `list_tournament_players` и
`get_pair_tournament_results` сохранили свои имена и исходный аргумент `tournamentId`.
Новые инструменты используют `tournament_id`.

## Инструменты записи

| Инструмент | Основные аргументы |
|---|---|
| `save_my_profile` | `first_name`, `surname`, `sport_category?` |
| `set_my_setting` | `key`, `value` |
| `create_tournament` | `name`, `scoring` |
| `set_tournament_setting` | `tournament_id`, `key`, `value` |
| `join_tournament` | `tournament_id`, `partner?` с `player_id` или `new_profile` |
| `leave_tournament`, `publish_preliminary_results`, `finish_tournament`, `leave_my_team` | `tournament_id` |
| `add_participant_as_director` | `tournament_id`, `player_id`, `partner_id?` |
| `add_tournament_director`, `remove_tournament_participant` | `tournament_id`, `player_id` |
| `replace_tournament_player` | `tournament_id`, `player_id`, `replacement_id` |
| `detach_tournament_as_player`, `detach_tournament_as_director` | `tournament_id` |
| `start_tournament` | `tournament_id` |
| `plan_tournament_movement` | `tournament_id`, `board_count`, `template_id`, `conflict_policy?` |
| `clear_tournament_schedule` | `tournament_id` |
| `add_scheduled_meeting` | `tournament_id`, `board_number`, `ns_pair_id`, `ew_pair_id`, `table_number`, `round_number?`, `conflict_policy?` |
| `remove_scheduled_meeting` | `tournament_id`, `board_number`, `ns_pair_id`, `ew_pair_id` |
| `swap_board_axes` | `tournament_id`, `board_number`, `first_pair_id`, `second_pair_id` |
| `register_my_team` | `tournament_id`, `partner_pair_id`, `name` |
| `register_team_as_director` | `tournament_id`, `first_pair_id`, `second_pair_id`, `name` |
| `dissolve_team_as_director` | `tournament_id`, `team_id` |
| `submit_board_result` | `board_ref`, `entry`; для отдельной сдачи `scoring`, `imp_trim_percent?`; для турнира `opponent_pair_id?`, `pair_side?` |
| `submit_my_tournament_result` | `tournament_id`, `board_number`, `entry`, `opponent_pair_id?`, `pair_side?` |
| `save_director_result` | `tournament_id`, `board_number`, `meeting`, `entry`, `expected_revision?` |
| `edit_my_last_entry` | `entry_id`, `expected_revision`, `entry` |
| `respond_to_confirmation` | `tournament_id`, `entry_id`, `expected_revision`, `decision` |
| `withdraw_board_from_movement` | `tournament_id`, `pair_id`, `board_number` |
| `submit_standalone_result` | `board_id`, `scoring`, `entry`, `imp_trim_percent?` |
| `create_standalone_board` | `board_number`, `pbn_text?` |
| `attach_board_to_tournament` | `tournament_id`, `board_id` |
| `import_tournament_pbn` | `tournament_id`, `pbn_text` или `upload_id` |
| `save_board_hand` | `board_ref`, `direction`, `hand_pbn`, `conflict_resolution?` |
| `restore_missing_hand`, `clear_board_deal`, `request_minimax` | `board_ref` |
| `recognize_hand_photo` | `board_ref`, `direction`, `upload_id` |
| `upload_tournament_file` | `media_type`, `content_base64` |
| `register_external_player` | `profile`. Для администратора |
| `reserve_telegram_link` | `player_id`, `username`. Для администратора |
| `publish_movement_template` | `template`. Для администратора |
| `save_my_movement_template` | `template` |

`board_ref` содержит `board_id` либо `tournament_id` и `board_number`.
`entry` содержит `contract`, `declarer?`, `lead?` и `result`, отклонение от контракта.
`meeting` содержит `meeting_id` из `get_entry_options` либо `ns_pair_id` и `ew_pair_id`
для ввода по парам. `format` принимает `json` или `html`. Командные результаты
доступны при включённой настройке `teams_enabled`.

Движение планируется отдельно от старта. `conflict_policy` принимает
`clear_conflicting` (по умолчанию) или `clear_all` (при конфликте очищает все
остальные неутверждённые назначения). Варианты, конфликтующие с утверждёнными
результатами, пропускаются. Предпросмотр показывает удаления черновиков и повторы
соперников. При ручном назначении столы нумеруются с 1. Если тур не указан,
выбирается первый подходящий.

Объект `template` содержит `type` (`howell` или `team_round_robin`),
`pairs_count`, `rounds_count`, `description?` и массив `meetings`. Во встрече
указываются `ns`, `ew`, `board_set_number`, `round_number` и `table_number`.
В шаблоне столы нумеруются с 0. Для каждого набора сдач командной встречи
ответный стол размещается в другом туре.
Командный шаблон допускает нечётное число команд и паузы отдельных пар.
Число пакетов определяется по использованным номерам наборов сдач и может
отличаться от числа туров. Число сдач должно делиться на число пакетов.

Отвязка сохраняет участие, права и сыгранные результаты. Повторная запись
существующего игрока восстанавливает привязку. Для судьи привязку восстанавливает
повторное назначение другим судьёй этого турнира.

Фото и PBN загружаются через `upload_tournament_file`. Допустимы `image/jpeg`,
`image/png`, `application/x-pbn` и размер до 4 МБ. Распознавание возвращает
кандидата на руку. Сохранение выполняется отдельной операцией.

Новый Telegram-пользователь может войти по ссылке из браузера с разрешением на
изменения и завершить регистрацию через `save_my_profile`. Отправка запроса по
username доступна для уже привязанных профилей.

Проверки OAuth, прав, предпросмотра, повторов и смены данных перед применением
запускаются через `./gradlew mcpTest`. Сквозные тесты используют временный PostgreSQL.
