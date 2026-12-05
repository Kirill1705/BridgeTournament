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
турнира и не переключает его.

## Маршруты

Все пути ниже указаны относительно `/api`. В таблицах `{current}` означает
`/tournaments/current`, `{player}` означает `/tournaments/current/player`,
а `{director}` означает `/tournaments/current/director`.

### Турниры и отчёты

| Метод и путь | Операция |
|---|---|
| `GET /tournaments` | Турниры, созданные за последний час |
| `POST /tournaments` | Создать турнир. Поля `name`, `countType` (IMP или MP), `withMovement`, при необходимости `boards` и `rounds` |
| `GET {current}` | Получить текущий турнир игрока и турнир судьи |
| `GET /tournaments/{id}/registration-players` | Получить участников, доступных при записи |
| `POST /tournaments/{id}/registrations` | Записаться. `partnerId` можно опустить |
| `POST /tournaments/{id}/registrations/with-new-partner` | Создать партнёра и записать пару одним запросом |
| `DELETE {player}` | Выйти из турнира |
| `GET {player}/entry-context` | Получить контекст ввода результата |
| `GET, POST {director}/directors` | Список судей, добавление по полю `userId` |
| `GET, POST {director}/players` | Список участников, добавление по полю `userId` |
| `POST {director}/pairs` | Записать пару по `firstPlayerId` и `secondPlayerId` |
| `DELETE {director}/players/{playerId}` | Удалить участника или его пару |
| `PUT {director}/players/{playerId}/replacement` | Заменить игрока. В теле `userId` нового участника |
| `POST {director}/start`, `/publish-results`, `/finish` | Перевести турнир на следующий этап |
| `POST {director}/boards` | Добавить имеющуюся сдачу по `boardId` |
| `GET {current}/results`, `/results/ranks`, `/results/protocols` | Текущие результаты, места, протоколы |
| `GET {current}/results/report?scoring=IMP` | Получить полный JSON-отчёт. Можно передать MP или опустить параметр |
| `GET {player}/results` | Получить персональные результаты |
| `GET {director}/players/{playerId}/results` | Получить персональные результаты игрока как судья |

### Команды

| Метод и путь | Операция |
|---|---|
| `GET {player}/team/registration-options` | Своя пара и свободные пары для регистрации |
| `POST, DELETE {player}/team` | Записать или распустить свою команду |
| `GET {director}/teams/registration-options` | Пары для записи команды судьёй |
| `GET, POST {director}/teams` | Получить список для роспуска или записать команду |
| `DELETE {director}/teams/{teamId}?tournamentId=…` | Распустить выбранную команду |
| `GET {current}/team-results?scoring=MP` | Получить командный отчёт с местами, встречами и протоколами |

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
| `GET, PUT …/deal/hands/{direction}` | Прочитать или записать руку. В теле PUT поля `hand` и, при подтверждении, `confirmedPreviousHand` |
| `POST …/deal/hands/{direction}/resolution` | Разрешить конфликт рук. Передайте руку и `confirmation` со снимком `conflict` и решением `CLEAR_CONFLICTS` или `CLEAR_ALL` |
| `DELETE …/deal`, `POST …/deal/restore` | Очистить расклад или восстановить руку |
| `POST …/minimax` | Поставить расчёт минимакса в очередь. Результат доступен в протоколе |
| `POST /boards/{id}/entries/mp` | Записать отдельный результат MP |
| `POST /boards/{id}/entries/imp` | Записать отдельный результат IMP. В теле `entry` и необязательная доля отсечения `trimFraction` |
| `GET {player}/boards/{number}/opponents` | Доступные пары соперников |
| `GET {director}/entry-options`, `GET {director}/boards/{number}/entry-pairs` | Режим турнира, пары для ввода судьёй. Для второй пары можно передать `firstPairPlayerId` |
| `POST {player}/boards/{number}/entries` | Внести `entry` как игрок. Без движения передаются `opponentId` и `pairSide` |
| `PUT {director}/boards/{number}/entries` | Внести `entry` как судья. Укажите `firstPairPlayerId`, `secondPairPlayerId` и, если нужно, `confirmedConflicts` из ответа `409` |
| `GET /entries/last`, `PUT /entries/last/{entryId}` | Посмотреть либо исправить последнюю запись. Для изменения передайте `revision` и `entry` |
| `POST /entries/{entryId}/confirm`, `/reject` | Подтвердить или отклонить запись с указанной `revision` |

Вместо `…` подставьте `/boards/{id}` или `{current}/boards/{number}`. Для
чтения, записи и разрешения конфликтов рук, восстановления и минимакса по
номеру укажите `?tournamentId=…` из `hand-context`.
`entry` содержит `contract`, `declarer`, `lead` и `result`. Для паса
используйте `{"contract":"pass","result":0}`.

### Движение, пользователи и настройки

| Метод и путь | Операция |
|---|---|
| `GET {player}/movement`, `/movement/next-round` | Своя карточка и следующая встреча |
| `GET {director}/players/{playerId}/movement` | Карточка пары игрока для судьи |
| `GET {director}/withdrawals/pairs`, `POST {director}/withdrawals` | Пары для снятия сдачи, снятие по `playerId` и `boardNumber`. При необходимости передайте `confirmedEntry` |
| `GET /users/by-surname?surname=…`, `/users/by-username?username=…` | Поиск общедоступных профилей. Для username можно указать `provider` |
| `GET /me`, `/me/csrf` | Текущий UUID, токен для изменения данных |
| `GET /me/settings`, `GET, PUT /me/settings/{key}` | Персональные настройки. Для PUT передайте `{"value":"true"}` или другое допустимое значение |
| `GET {director}/settings`, `GET, PUT {director}/settings/{key}` | Настройки турнира судьи |
| `GET, POST /admin/users`, `PUT /admin/users/{userId}` | Общий список, создание и обновление профиля |
| `GET /admin/users/by-surname`, `/admin/users/by-username` | Поиск с обязательным `tournamentId`, включая локальные профили этого турнира |
| `POST /admin/users/{userId}/external-links` | Зарезервировать привязку по `provider` и `username` |
| `POST /admin/identities/resolve`, `PUT /admin/identities/profile`, `POST /admin/identities/contexts` | Поиск, запись профиля и чтение контекстов внешних учётных записей в локальной базе |
| `POST /admin/movements` | Записать шаблон движения |
| `POST /admin/board-analysis/results`, `/failures` | Передать в порт результат или ошибку расчёта |

Ошибки возвращаются как `application/problem+json`. Основные ответы:
`400` для некорректного запроса, `401` для запроса без действительных учётных
данных, `403` при отсутствии доступа, `404` для отсутствующего ресурса, `409`
при конфликте с текущим состоянием и `422` для недопустимых входных данных.
В ответах `409`, требующих подтверждения, поле `code` указывает тип конфликта.

`./gradlew localApiTest` проверяет API на временной PostgreSQL через Docker.
`./gradlew check bootJar` проверяет и собирает обычное приложение.
