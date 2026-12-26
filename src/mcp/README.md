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
`bootVpsJar` вместе с веб-бэкендом. Задачи `bootMcpJar` и `bootJar` собирают
бота с MCP и бота без дополнительных адаптеров соответственно.

## Локальный HTTPS

В IDEA выберите **BridgeTournament Bot + MCP HTTPS**. Из терминала тот же запуск
выполняет `bash scripts/run-mcp-https.sh`. Нужен OpenSSL. При первом запуске
скрипт создаёт локальный сертификат и CA в `.local/mcp-tls/`, затем поднимает
тот же профиль `mcp-https`, который использует VPS. Адрес MCP по умолчанию —
`https://127.0.0.1:8443/mcp`. Порт можно задать через `MCP_HTTPS_PORT`,
отдельный файл переменных — через `MCP_HTTPS_ENV_FILE`.

Проверка TLS и адреса MCP с локальным CA:

```sh
curl --fail --cacert .local/mcp-tls/ca.pem \
  https://127.0.0.1:8443/.well-known/oauth-protected-resource
```

Для MCP Inspector передайте ему CA через
`NODE_EXTRA_CA_CERTS="$PWD/.local/mcp-tls/ca.pem"` и используйте HTTPS-адрес.
По истечении срока сертификата переместите каталог `.local/mcp-tls/`, повторите
запуск и обновите доверенный CA в клиенте.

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

MCP использует Streamable HTTP и Bearer-токены. Для первого входа агенту нужны
адрес MCP и Telegram-имя пользователя. Ссылки на оба HTTP-эндпоинта входа
содержатся в `telegram_auth` публичных метаданных ресурса, на которые указывает
`WWW-Authenticate` в ответе `401` от `/mcp`.

1. Отправьте `POST /auth/telegram/start` с `Content-Type: application/json` и телом
   `{"username":"@TELEGRAM_USERNAME","scope":"bridge:read"}`. Для доступа на
   запись запросите `"scope":"bridge:read bridge:write"`. Без поля `scope`
   выдаётся доступ на чтение.
2. Ответ `202` содержит `device_code`, `user_code`, `expires_in` и `interval`.
   Сохраните `device_code` в клиенте и покажите пользователю только короткий
   `user_code`. Пользователь сверяет его с сообщением бота, проверяет указанные
   права и нажимает «Разрешить» или «Отклонить» в Telegram.
3. Периодически отправляйте `POST /auth/telegram/token` с JSON
   `{"device_code":"<значение из ответа>"}`. Пока пользователь решает, ответ
   содержит `authorization_pending` с HTTP `202`. Ждите как минимум `interval`
   секунд между опросами. При HTTP `429` с `slow_down` используйте
   `Retry-After`. При `access_denied` или `expired_token` прекратите опрос.
4. После подтверждения ответ `200` содержит `access_token`, `token_type` и
   `scope`. Отправляйте токен в заголовке `Authorization: Bearer <токен>`
   при запросах к `/mcp`. Для проверки можно вызвать `get_my_context`.

Бот отправляет подтверждение в известный ему личный чат. Если сообщение
не пришло, проверьте Telegram-имя и отправьте боту `/start`. Для доступа на
чтение нужен заполненный профиль. При запросе записи через известный личный
чат профиль можно создать через `save_my_profile` после подтверждения.

Запрос живёт пять минут по умолчанию. Срок задаётся в `MCP_LOGIN_TIMEOUT`.
Новый запрос для того же имени можно начать через минуту. После перезапуска
ожидающий запрос нужно создать заново. Выданные токены бессрочные и хранятся
на сервере в виде хешей. Ранее выданные токены продолжают работать.

## Разрешения и подтверждение

Сообщение в Telegram показывает запрошенные права. Каждый вызов использует
подтверждённый профиль. Права игрока или судьи проверяются для запрошенного турнира.

Если включено подтверждение действий MCP, для операций, которые меняют опубликованные
результаты, удаляют данные или меняют состав или этап турнира, сначала вызовите
`preview_change(operation, arguments)`. Передайте полученный `confirmation_token`
в `request_change_confirmation`.
После нажатия «Подтвердить» в Telegram вызовите исходную операцию записи с теми же
аргументами и этим токеном. Состояние можно проверить через `get_change_confirmation`.
Если затронутые данные изменились, сервер вернёт `PREVIEW_STALE`.

В `/profile` → «Мои настройки» в Telegram есть переключатель «Подтверждать
изменения агента MCP». По умолчанию он выключен. Включите его, чтобы подтверждать
такие операции в Telegram. Текущее значение видно в `get_my_settings`.

Для обычных сетевых повторов операции записи поддерживают `idempotency_key`.
После успешной записи повтор с тем же ключом и аргументами возвращает её итог.
Подтверждения, загруженные файлы и статусы фоновых задач хранятся в памяти процесса.
Токен подтверждения действует 30 минут. Журнал событий турнира сохраняется в
PostgreSQL и начинает заполняться после применения миграции.

## Работа судьи с несколькими турнирами

Вызовите `list_director_tournaments` с необязательным `query` для поиска по названию
или фамилии судьи. Список включает завершённые турниры, сначала идут новые.
Поле `selected` указывает на текущую судейскую привязку в Telegram.
Для просмотра и редактирования любого из своих турниров передавайте его `tournament_id`.
В запросах к сдаче используйте `board_ref` с `tournament_id` и `board_number`.
Это работает и после отвязки. Предпросмотр, запись и чтение по ID сохраняют выбор
в Telegram. Для действий в роли игрока действуют прежние правила привязки.

Команда `switch_director_tournament` с одним `tournament_id` сразу меняет ваш выбор
в Telegram. Участие и результаты сохраняются. Игровая привязка к другому турниру
при этом снимается. Чтобы предложить переключение другому действующему судье,
передайте также его `director_id` из `list_tournament_participants` с `kind=directors`.
Для нового судьи используйте `add_tournament_director`. По умолчанию ему предлагается
выбрать турнир в Telegram. Параметр `invite=false` отключает это приглашение.
Права судьи действуют сразу, а привязку меняет только принятие приглашения.
Приглашения доступны до завершения турнира.
Ответ `invitation_requested` означает запрос на отправку. Получение сообщения и
ответ судьи он не подтверждает.

## Инструменты чтения

| Инструмент | Аргументы |
|---|---|
| `get_my_context`, `get_my_last_entry`, `get_my_settings` | Без аргументов |
| `list_director_tournaments` | `query?`, `limit?`, `cursor?` |
| `list_registration_tournaments` | `limit?`, `cursor?` |
| `get_tournament_context`, `get_registration_options`, `get_next_round` | `tournament_id` |
| `search_players` | `query`, `by` (`surname` или `telegram_username`), `tournament_id?`, `limit?`, `cursor?` |
| `list_tournament_participants` | `tournament_id`, `kind?`, `limit?`, `cursor?` |
| `get_team_registration_options` | `tournament_id`, `as_role` |
| `get_tournament_readiness` | `tournament_id`, `transition` |
| `get_movement_card` | `tournament_id`, `pair_id?` |
| `get_tournament_schedule` | `tournament_id`, `format?`. Для судьи |
| `search_movement_templates` | `pairs_count?`, `rounds_count?`, `team?`, `limit?`, `cursor?`. Общие и свои шаблоны без выбора турнира |
| `get_movement_template` | `template_id` из `search_movement_templates`. Возвращает состав встреч шаблона |
| `list_movement_templates` | `tournament_id`, `board_count`. Общие шаблоны и личные шаблоны судей турнира |
| `find_scheduled_meetings` | `tournament_id`, `ns_pair_id`, `ew_pair_id` |
| `list_tournament_boards` | `tournament_id`, `board_numbers?`, `status?`, `limit?`, `cursor?` |
| `get_entry_options` | `tournament_id`, `board_number`, `as_role`, `first_pair_id?` |
| `list_pending_confirmations` | `tournament_id`, `scope`, `board_number?`, `limit?`, `cursor?` |
| `get_opening_leads` | `tournament_id`, `board_number`, `entry_id`, `expected_revision`. Для судьи |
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
| `add_participant_as_director` | `tournament_id`, `player_id`, `partner_id?`, `active_pair_id?` |
| `switch_director_tournament` | `tournament_id`, `director_id?` |
| `add_tournament_director` | `tournament_id`, `player_id`, `invite?` |
| `remove_tournament_participant` | `tournament_id`, `player_id` |
| `replace_tournament_player` | `tournament_id`, `player_id`, `replacement_id` |
| `detach_tournament_as_player`, `detach_tournament_as_director` | `tournament_id` |
| `start_tournament` | `tournament_id` |
| `plan_tournament_movement` | `tournament_id`, `board_count`, `template_id`, `conflict_policy?` |
| `clear_tournament_schedule` | `tournament_id` |
| `add_scheduled_meeting` | `tournament_id`, `board_number`, `ns_pair_id`, `ew_pair_id`, `table_number`, `round_number?`, `conflict_policy?` |
| `remove_scheduled_meeting` | `tournament_id`, `board_number`, `ns_pair_id`, `ew_pair_id` |
| `swap_movement_pairs` | `tournament_id`, `first_pair_id`, `second_pair_id`, `accept_warnings?` |
| `swap_board_axes` | `tournament_id`, `board_number`, `first_pair_id`, `second_pair_id` |
| `register_my_team` | `tournament_id`, `partner_pair_id`, `name` |
| `register_team_as_director` | `tournament_id`, `first_pair_id`, `second_pair_id`, `name` |
| `dissolve_team_as_director` | `tournament_id`, `team_id` |
| `submit_board_result` | `board_ref`, `entry`; для отдельной сдачи `scoring`, `imp_trim_percent?`; для турнира `opponent_pair_id?`, `pair_side?` |
| `submit_my_tournament_result` | `tournament_id`, `board_number`, `entry`, `opponent_pair_id?`, `pair_side?` |
| `save_director_result` | `tournament_id`, `board_number`, `meeting`, `entry`, `expected_revision?` |
| `edit_my_last_entry` | `entry_id`, `expected_revision`, `entry` |
| `respond_to_confirmation` | `tournament_id`, `entry_id`, `expected_revision`, `decision` |
| `withdraw_board_from_movement` | `tournament_id`, `pair_id`, `board_number`, `entry_id?`, `expected_revision?` |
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
выбирается самый ранний подходящий из уже существующих туров. Если такого нет,
используется наименьший свободный номер тура. Назначения за тем же столом с теми же
парами и осями дополняют встречу.

Перед `swap_movement_pairs` вызовите `preview_change`. Обмен затрагивает все сдачи
без результата и черновика, включая остаток начатых встреч. Состав команд сохраняется.
При предупреждениях покажите их судье. После согласия повторите предпросмотр и операцию
с `accept_warnings=true`. Без согласия запись вернёт `SWAP_WARNINGS`. Назначить игроку
одну сдачу дважды нельзя даже с этим флагом. Ответ содержит новые назначения
`assignments`, число сохранённых результатов и черновиков `unchanged` и предупреждения `warnings`.

В серверном журнале начало и завершение вызова MCP связаны полем `call_id`.
Журнал показывает инструмент, пользователя, идентификаторы целей, исход и время
выполнения. При применении движения также видны назначенные сдачи, пары, туры,
столы, снятые назначения и шаблон. Содержимое загруженных файлов и ключи доступа
исключены из журнала вызовов.

Объект `template` содержит `type` (`howell` или `team_round_robin`),
`pairs_count`, `rounds_count`, `description?` и массив `meetings`. Во встрече
указываются `ns`, `ew`, `board_set_number`, `round_number` и `table_number`.
В шаблоне столы нумеруются с 0. Для каждого набора сдач командной встречи
ответный стол размещается в другом туре.
Командный шаблон допускает нечётное число команд и паузы отдельных пар.
Число пакетов определяется по использованным номерам наборов сдач и может
отличаться от числа туров. Число сдач должно делиться на число пакетов.

При запросе атак и удалении результата берите `entry_id` и `expected_revision`
из полей `id` и `revision` нужной строки `rows[].result` в `get_board_protocol`.
При ошибке `ENTRY_CHANGED` перечитайте протокол и заново уточните действие.
Для удаления рекомендуются оба поля. Старый вызов без них работает с текущим
результатом пары, а при его отсутствии откладывает назначенную сдачу.
При удалении результата сдача также снимается с этой встречи обеих пар.

Для `get_opening_leads` нужен утверждённый контракт с разыгрывающим и полный расклад.
В `results` каждой карте атакующего соответствует отклонение от контракта при игре
на открытых картах. Ноль означает выполнение ровно, положительные числа дают
лишние взятки, отрицательные означают подсад. Поле `played_lead` содержит фактическую
атаку, если она указана. Лимит расчёта составляет пять секунд. Настройка
`show_opening_leads` через `set_my_setting` управляет автоматическим показом атак
в Telegram и не требуется для отдельного запроса MCP.

Повторный вызов `add_participant_as_director` с двумя участниками существующей пары
выбирает этот турнир у обоих игроков с привязанным Telegram. Порядок игроков не важен.
В ответе `pair_id` остаётся прежним, `already_registered` равен `true`, а `restored_bindings`
показывает число игроков со связанным Telegram, включая тех, кто уже выбрал турнир.
С другим партнёром операция отклоняется. Для восстановления во время игры передайте
`active_pair_id` из состава. Тогда операция разрешена только в статусе `STARTED` для
пары с указанным UUID и теми же двумя игроками. Создание новой пары исключено.

Отвязка сохраняет участие, права и сыгранные результаты. Повторная запись
существующего игрока восстанавливает привязку. Обе роли могут быть активны
в одном турнире. Запись игроком в другой турнир снимает судейскую привязку,
а создание турнира делает его текущим для создателя.

Фото и PBN загружаются через `upload_tournament_file`. Допустимы `image/jpeg`,
`image/png`, `application/x-pbn` и размер до 4 МБ. Распознавание возвращает
кандидата на руку. Сохранение выполняется отдельной операцией.

Новый Telegram-пользователь может войти по ссылке из браузера с разрешением на
изменения и завершить регистрацию через `save_my_profile`. Отправка запроса по
username доступна для уже привязанных профилей.

Проверки входа через Telegram, прав, предпросмотра, повторов и смены данных перед применением
запускаются через `./gradlew mcpTest`. Сквозные тесты используют временный PostgreSQL.
