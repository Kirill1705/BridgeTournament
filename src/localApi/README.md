# Локальный REST API

`./gradlew bootRunLocalApi` запускает API на `127.0.0.1:8081` с профилем
`local-api`. Для запуска нужны обычные переменные подключения к локальной
PostgreSQL. Этот профиль отключает запуск Telegram-бота и доставку уведомлений
в Telegram. Релизный `bootJar` собирается из `main`. Контроллеры, Spring MVC и
Spring Security из `localApi` используются только локальным запуском.

## Учётные записи

Создайте файл `.local/local-api/application-local-api.yaml` и укажите UUID
пользователей из локальной базы. В этом примере пароли передаются в переменных
окружения `LOCAL_API_PLAYER_PASSWORD` и `LOCAL_API_JUDGE_PASSWORD`.

```yaml
bridge:
  local-api:
    accounts:
      - name: player
        user-id: 00000000-0000-0000-0000-000000000001
        password: ${LOCAL_API_PLAYER_PASSWORD}
      - name: judge
        user-id: 00000000-0000-0000-0000-000000000002
        password: ${LOCAL_API_JUDGE_PASSWORD}
```

Для локальной административной учётной записи добавьте отдельному аккаунту
`admin: true`. Права судьи в текущем турнире проверяются по UUID пользователя
в базе. Для пробных профилей можно использовать `scripts/seed-test-users.sql`.

```sh
set -a
source .env
set +a
SPRING_CONFIG_ADDITIONAL_LOCATION=file:./.local/local-api/ ./gradlew bootRunLocalApi
```

В другом терминале проверьте вход. `curl` запросит пароль.

```sh
curl -u judge http://127.0.0.1:8081/api/me
```

У всех запросов используется HTTP Basic. Для изменения данных сначала сделайте
`GET /api/me/csrf` с теми же учётными данными. Сохраните cookie из ответа и
передавайте её вместе с заголовком из поля `headerName` и значением из поля
`token`. Postman сохраняет cookie автоматически. В JSON передавайте
`Content-Type: application/json`.

Операции с текущим турниром используют тот же контекст игрока или судьи, что и
бот. Идентификатор инициатора запроса берётся из локальной учётной записи.
`tournamentId` в запросах подтверждения служит для проверки выбранного
турнира и не переключает его. Заголовок ответа `X-Operation-Id` связывает
запрос с записями `rest_request_started`, `input_port_called` и
`rest_request_finished` в журнале. Ищите это значение в поле `operation_id`.

## Маршруты

Все пути ниже указаны относительно `/api`. В таблицах `{current}` означает
`/tournaments/current`, `{player}` означает `/tournaments/current/player`,
а `{director}` означает `/tournaments/current/director`.

### Турниры и отчёты

| Метод и путь | Операция |
|---|---|
| `GET /tournaments` | Турниры, созданные за последний час |
| `POST /tournaments` | Создать турнир. Поля `name` и `countType` (IMP или MP) |
| `GET {current}` | Текущие роли игрока и судьи. Обе роли могут быть активны только в одном турнире |
| `GET /tournaments/{id}/registration-players` | Получить участников, доступных при записи |
| `POST /tournaments/{id}/registrations` | Записаться. `partnerId` можно опустить |
| `POST /tournaments/{id}/registrations/with-new-partner` | Создать партнёра и записать пару одним запросом |
| `DELETE {player}` | Выйти из турнира вместе с партнёром |
| `DELETE {player}/binding?tournamentId=…`, `DELETE {director}/binding?tournamentId=…` | Снять привязку только выбранной роли, сохранив состав, полномочия и результаты |
| `PUT /tournaments/{id}/player/binding` | Восстановить привязку игрока, уже состоящего в незавершённом турнире |
| `GET {player}/entry-context` | Получить контекст ввода результата |
| `GET, POST {director}/directors` | Список судей, добавление по полю `userId` |
| `GET, POST {director}/players` | Список участников, добавление по полю `userId` |
| `POST {director}/pairs` | Записать пару по `firstPlayerId` и `secondPlayerId` |
| `POST {director}/pairs/with-registration` | Записать пару и создать недостающие профили в одной транзакции |
| `GET {director}/players/{playerId}/removal` | Проверить состав пары и список её несыгранных назначений `unplayed` |
| `DELETE {director}/players/{playerId}` | Удалить участника или пару. При наличии назначений передайте снимок из предпросмотра или поле `confirmation` из ответа `409` целиком в теле |
| `PUT {director}/players/{playerId}/replacement` | Заменить игрока. В теле `userId` нового участника |
| `GET {director}/start-options` | Состав перед стартом |
| `POST {director}/start`, `/publish-results`, `/finish` | Перевести турнир на следующий этап. Для старта можно указать `?tournamentId=…` |
| `POST {director}/cancel-start` | Отменить старт турнира с движением и сбросить расписание, пока нет результатов и черновиков |
| `POST {director}/boards` | Добавить имеющуюся сдачу по `boardId` |
| `GET {current}/results`, `/results/ranks`, `/results/protocols` | Текущие результаты, места, протоколы |
| `GET {current}/results/report?scoring=IMP` | Получить полный JSON-отчёт. Можно передать MP или опустить параметр |
| `GET {player}/results` | Получить персональные результаты |
| `GET {director}/players/{playerId}/results` | Получить персональные результаты игрока как судья |

Изменение привязки возвращает `{"changed":true}` или `{"changed":false}`.
Для восстановления привязки судьи другой активный судья повторно добавляет
его через `POST {director}/directors`.

Для `/pairs/with-registration` у каждого игрока задайте одно из полей
`playerId` или `profile`. Новые профили видны в пределах этого турнира.
При создании пары сервер возвращает `201`. Если передать два `playerId` уже
записанной пары в любом порядке, сервер восстановит выбор турнира для игроков
с Telegram и вернёт `200` с полями `pairId`, `alreadyRegistered` и `restoredBindings`.
Если хотя бы один игрок состоит в другой паре, ответ — `409`.

```json
{
  "tournamentId": "00000000-0000-0000-0000-000000000010",
  "first": {"playerId": "00000000-0000-0000-0000-000000000001"},
  "second": {"profile": {"name": "Анна", "surname": "Орлова", "sportCategory": 2.5}}
}
```

### Сведения о выбранном турнире

Для всех запросов таблицы подставьте перед путём `/api/tournaments/{id}`.
UUID должен соответствовать активной роли. Доступ проверяется при каждом запросе.

| Метод и путь | Операция |
|---|---|
| `GET /players` | Судья видит весь состав, игрок видит себя или свою пару |
| `GET /directors`, `GET /teams`, `GET /settings` | Судьи, команды и текущие настройки |
| `GET /readiness?transition=start` | Для судьи. Проверить `start`, `publish_preliminary` или `finish` без изменения этапа. Ответ содержит `blockers`, `warnings` и `roster` |
| `GET /boards` | Номера сдач и количество утверждённых записей и черновиков. Для игрока учитываются только его встречи |
| `GET /confirmations?scope=mine_to_confirm` | Черновики для подтверждения. `mine_submitted` показывает свои записи, `tournament` доступен только судье |
| `GET /director/boards/{number}/meetings` | Судейский список встреч со сведениями о ревизии. Необязательный фильтр `pairId` |
| `GET /boards/{number}/team-diagnostics` | При доступе к результатам проверить, играли ли пары команды с разными соперниками. Фильтры `teamId`, `opponentTeamId` |

### Команды

| Метод и путь | Операция |
|---|---|
| `GET {player}/team/registration-options` | Своя пара и свободные пары для регистрации |
| `POST, DELETE {player}/team` | Записать или распустить свою команду |
| `GET {director}/teams/registration-options` | Пары для записи команды судьёй |
| `GET, POST {director}/teams` | Получить список для роспуска или записать команду |
| `DELETE {director}/teams/{teamId}?tournamentId=…` | Распустить выбранную команду |
| `GET {current}/team-results?scoring=MP` | Получить командный отчёт с местами, встречами и протоколами |

Командный отчёт и диагностика доступны при включённой настройке
`TEAMS_ENABLED`, в том числе при командном движении. Для запросов
`{current}/results`, `{current}/results/report` и `{current}/team-results`
можно добавить параметр `tournamentId`, чтобы проверить выбранный турнир.

При записи команды передайте `tournamentId`, `firstPairId`, `secondPairId` и
`name`. Для перезаписи судьёй повторите запрос с `confirmedTeamIds` из
актуального ответа `409`.

### Сдачи, расклады и ввод

| Метод и путь | Операция |
|---|---|
| `POST /boards` | Создать отдельную сдачу. Поля `number` и необязательное `pbn` |
| `POST {director}/boards/pbn-imports` | Импорт PBN в текущий турнир. Поле `pbn` |
| `GET {current}/boards/hand-context` | Текущий турнир для ввода расклада |
| `GET /boards/{id}/protocol`, `GET {current}/boards/{number}/protocol` | Протокол по внутреннему ID или номеру |
| `POST …/protocol` | Подтвердить просмотр ещё не сыгранной сдачи судьёй, который сам участвует в турнире |
| `GET, PUT …/deal/hands/{direction}` | Прочитать или записать руку. В теле PUT поля `hand` и, при подтверждении, `confirmedPreviousHand` |
| `POST …/deal/hands/{direction}/recognition` | Передайте JPEG или PNG до 4 МБ в теле с `Content-Type: image/jpeg` или `image/png`. Ответ `hand` содержит предложенную руку в PBN. Для сохранения используйте отдельный PUT |
| `POST …/deal/hands/{direction}/resolution` | Разрешить конфликт рук. Передайте руку и `confirmation` со снимком `conflict` и решением `CLEAR_CONFLICTS` или `CLEAR_ALL` |
| `GET …/deal/clear-preview`, `DELETE …/deal` | Проверить связи сдачи с турнирами и очистить расклад вместе с минимаксом |
| `GET {director}/boards/deals/clear-preview`, `DELETE {director}/boards/deals` | Проверить общие сдачи и очистить все расклады и минимаксы турнира. Ответ содержит число очищенных сдач `count` |
| `POST …/deal/restore` | Восстановить недостающую руку |
| `POST …/minimax` | Поставить расчёт в очередь. Ответ `202` содержит `jobId` и `state` |
| `GET /boards/minimax/{jobId}` | Только для автора запроса. Состояния `PENDING`, `COMPLETED`, `FAILED`. При ошибке есть поле `failure`. Итоговый минимакс доступен в протоколе |
| `POST /boards/{id}/entries/mp` | Записать отдельный результат MP |
| `POST /boards/{id}/entries/imp` | Записать отдельный результат IMP. В теле `entry` и необязательная доля отсечения `trimFraction` |
| `GET {player}/boards/{number}/opponents` | Доступные пары соперников |
| `GET {director}/entry-options`, `GET {director}/boards/{number}/entry-pairs` | Флаги `withMovement` и `correctionOnly`, пары для ввода судьёй. В завершённом турнире возможна только правка существующего результата. Для второй пары можно передать `firstPairPlayerId` |
| `POST {player}/boards/{number}/entries` | Внести `entry` как игрок. Без движения передаются `opponentId` и `pairSide` |
| `PUT {director}/boards/{number}/entries` | Внести `entry` как судья. Укажите `firstPairPlayerId`, `secondPairPlayerId` и, если нужно, `confirmedConflicts` из ответа `409` |
| `GET /entries/last`, `PUT /entries/last/{entryId}` | Посмотреть либо исправить последнюю запись. Для изменения передайте `revision` и `entry` |
| `POST /entries/{entryId}/confirm`, `/reject` | Подтвердить или отклонить запись с указанной `revision` |

Вместо `…` подставьте `/boards/{id}` или `{current}/boards/{number}`. Для
чтения, распознавания, записи и разрешения конфликтов рук, восстановления и минимакса по
номеру укажите `?tournamentId=…` из `hand-context`.
`entry` содержит `contract`, `declarer`, `lead` и `result`. Для паса
используйте `{"contract":"pass","result":0}`.

Для игры вне расписания добавьте `?outsideMovement=true` к `entry-context`,
`opponents` и запросу записи результата игроком. В теле передайте `opponentId`
одного из игроков соперничающей пары и `pairSide` своей пары (`NS` или `EW`).
При наличии командного протокола ответы на запись и просмотр сдачи содержат
`teamProtocol` с собственным столом и столом партнёров по команде.

Просмотр по номеру использует судейскую роль, если она активна. По ID судейские
права действуют только для сдач выбранного турнира. При ответе `409` с кодом
`unplayed-board` покажите игроку предупреждение. После согласия отправьте
объект из `confirmation` как тело POST на тот же путь. При смене турнира
или сдачи начните просмотр заново.

Для общей сдачи и массовой очистки передайте в теле DELETE весь ответ
`clear-preview` или объект из `confirmation` ответа `409` без обёртки.
Проверяйте список связанных турниров перед подтверждением. Очистка затрагивает
все связанные турниры и сохраняет результаты. Для одной сдачи без общих
связей тело необязательно. Очистка запрещена в завершённых турнирах.

Распознавание использует `HAND_RECOGNITION_URL`. При недоступном сервисе
вернётся `503`. Статусы минимакса хранятся в памяти до часа и сбрасываются
при перезапуске. При достижении 128 записей новые запросы вытесняют старые
завершённые задания.

### Движение и расписание

| Метод и путь | Операция |
|---|---|
| `GET {player}/movement`, `/movement/next-round` | Своя карточка и следующая встреча |
| `GET {director}/players/{playerId}/movement` | Карточка пары игрока для судьи |
| `GET {director}/withdrawals/pairs`, `POST {director}/withdrawals` | Пары для снятия сдачи, снятие по `playerId` и `boardNumber`. При необходимости передайте `confirmedEntry` |
| `GET {current}/meetings/pairs` | Идентификатор текущего турнира и пары для поиска встреч |
| `GET {current}/meetings?tournamentId=…&nsPairId=…&ewPairId=…` | Туры, столы и сдачи для выбранных осей двух пар |
| `GET {director}/schedule` | Полное расписание, включая сыгранные встречи, текущие пары и все известные пары |
| `GET {director}/schedule/templates?tournamentId=…&boardCount=…` | Подходящие общие и личные шаблоны судей турнира |
| `POST {director}/schedule/template` | Запланировать движение по `templateId` и `boardCount` |
| `POST {director}/schedule/meetings` | Назначить сдачу. Поля `boardNumber`, `nsPairId`, `ewPairId`, `tableNumber` и необязательный `roundNumber` |
| `POST {director}/schedule/meetings/removal` | Снять назначение по `boardNumber`, `nsPairId` и `ewPairId` |
| `POST {director}/schedule/clear` | Удалить назначения без утверждённых результатов, включая связанные черновики |
| `POST {director}/schedule/swap-pairs` | Обменять оставшиеся назначения двух пар. Поля `firstPairId`, `secondPairId`. Результаты и черновики остаются у исходных пар |
| `POST {director}/schedule/swap-axes` | Поменять оси в назначении или утверждённом результате. Поля `boardNumber`, `firstPairId`, `secondPairId` |

#### Как применить изменение расписания

1. Отправьте POST на выбранный путь `/schedule/…` с `tournamentId` и
   полями операции. Первая отправка без поля `confirmation` возвращает
   предпросмотр с HTTP `200`. Расписание остаётся прежним.
2. Для обычных изменений проверьте `edit.additions`, `edit.conflicts`,
   `edit.skipped`, `edit.repeatedOpponents` и число удаляемых черновиков
   `removedDrafts`. При смене осей проверьте `planned` и `recorded`.
   При обмене пар покажите судье новую рассадку `after`, число сохранённых
   результатов и черновиков `unchanged` и предупреждения `warnings`. Если игроку
   достанется один номер сдачи дважды, сервер вернёт `409` без изменения расписания.
3. Повторите тот же POST, добавив в исходное тело поле `confirmation`
   со всем объектом из ответа первого запроса. При успехе сервер вернёт
   `204`. Сервер заново рассчитывает план и проверяет расписание под
   блокировкой. При `409` проверьте новый план перед повторной отправкой.

Пример первого запроса для `POST /api/tournaments/current/director/schedule/meetings`

```json
{
  "tournamentId": "00000000-0000-0000-0000-000000000010",
  "boardNumber": 3,
  "nsPairId": "00000000-0000-0000-0000-000000000011",
  "ewPairId": "00000000-0000-0000-0000-000000000012",
  "tableNumber": 1
}
```

Для ручного назначения `tableNumber` и `roundNumber` начинаются с 1.
Без `roundNumber` сервис выбирает самый ранний подходящий тур. В результатах
поиска встреч столы также начинаются с 1. Внутри `placement`, в добавлениях
плана и в файлах шаблонов столы нумеруются с 0.

По умолчанию при назначении или применении шаблона удаляются только
конфликты. Чтобы при конфликте убрать все остальные неутверждённые назначения,
укажите `"clearAll":true` уже в первом запросе. Если в ответе `clearAll` равно
`true`, список удалений находится в `edit.allRemovals`. Утверждённые результаты
сохраняются в обоих режимах.

### Пользователи, шаблоны и настройки

| Метод и путь | Операция |
|---|---|
| `GET /users/by-surname?surname=…`, `/users/by-username?username=…` | Поиск общедоступных профилей. Для username можно указать `provider`. Участники и судьи могут добавить `tournamentId`, чтобы искать также локальные профили своего текущего турнира |
| `GET /me`, `/me/csrf` | Текущий UUID, токен для изменения данных |
| `GET /me/profile`, `PUT /me/profile/{field}` | Свой профиль. Укажите `NAME`, `SURNAME` или `SPORT_CATEGORY` и тело вида `{"value":"Анна"}`. Разряд от −5 до 5, для сброса передайте `"-"` |
| `GET, POST /me/movements`, `GET /me/movements/{templateId}` | Список личных шаблонов, создание и чтение своего шаблона со всеми встречами |
| `GET /me/settings`, `GET, PUT /me/settings/{key}` | Персональные настройки. Для PUT передайте `{"value":"true"}` или другое допустимое значение |
| `GET {director}/settings`, `GET, PUT {director}/settings/{key}` | Настройки турнира судьи |
| `GET, POST /admin/users`, `PUT /admin/users/{userId}` | Общий список, создание и обновление профиля |
| `GET /admin/users/by-surname`, `/admin/users/by-username` | Поиск с обязательным `tournamentId`, включая локальные профили этого турнира |
| `POST /admin/users/{userId}/external-links` | Зарезервировать привязку по `provider` и `username` |
| `GET /admin/identities` | Список привязанных аккаунтов. Параметры `provider` (по умолчанию `TELEGRAM`), `afterExternalId`, `limit` (1–500, по умолчанию 100) |
| `GET /admin/identities/by-username?username=…`, `GET /admin/users/{userId}/identities/{provider}` | Найти привязку по имени пользователя или UUID профиля |
| `POST /admin/identities/resolve`, `PUT /admin/identities/profile`, `POST /admin/identities/contexts` | Поиск, запись профиля и чтение контекстов внешних учётных записей в локальной базе |
| `POST /admin/movements` | Записать общий шаблон движения |
| `POST /admin/board-analysis/results`, `/failures` | Передать в порт результат или ошибку расчёта |

В `POST /me/movements` и `POST /admin/movements` передайте `type`
(`howell` или `team_round_robin`), `roundsCount`, `pairsCount`, необязательное
`description` и массив `body`. Например, для одного стола подходит такой шаблон

```json
{
  "type": "howell",
  "roundsCount": 1,
  "pairsCount": 2,
  "body": [{"ns": 1, "ew": 2, "boardSetNumber": 1, "roundNumber": 1, "tableNumber": 0}]
}
```

### Ошибки и тесты

Ошибки возвращаются как `application/problem+json`. Основные ответы включают
`400` для некорректного запроса, `401` для запроса без действительных учётных
данных, `403` при отсутствии доступа, `404` для отсутствующего ресурса, `409`
при конфликте с текущим состоянием и `422` для недопустимых входных данных.
При слишком большом фото сервер вернёт `413`, при неподдерживаемом типе
содержимого — `415`. В ответах `409`, требующих подтверждения, поле `code`
указывает тип конфликта.

`./gradlew localApiTest` проверяет API на временной PostgreSQL через Docker.
Эти тесты входят в `./gradlew check`. Задачи `bootJar` и `bootMcpJar` собирают
приложение без локальных REST-контроллеров. В `bootVpsJar` входят контроллеры
сайта с авторизацией через веб-сессию. Локальные аккаунты и HTTP Basic остаются в `localApi`.
