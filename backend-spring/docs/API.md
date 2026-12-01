# REST API «Память»

Защищённые маршруты принимают `Authorization: Bearer <token>`. Ошибки содержат поле `error` с описанием. HTTP-ответы включают `X-Correlation-ID`, который можно задать корректным UUID в запросе.

Списки с пагинацией принимают `page` от 1 и `limit` от 1 до 100. Ответ содержит `data`, `page`, `limit`, `total` и `totalPages`.

## Авторизация

| Метод и путь | Тело или результат |
|---|---|
| `POST /api/auth/register` | `login`, `password`, `fullName`, `phone`, необязательный `email`. Создаёт клиента |
| `POST /api/auth/login` | `login`, `password` |
| `POST /api/auth/refresh` | `refreshToken`. Выдаёт новую пару и отзывает переданный refresh-токен |
| `POST /api/auth/logout` | `refreshToken`. Отзывает серверную refresh-сессию |
| `GET /api/auth/me` | Текущая учётная запись и профиль клиента при наличии |
| `POST /api/auth/password` | `currentPassword`, `newPassword`. Отзывает прежние токены и выдаёт новую пару |

Вход, регистрация, обновление токена и смена пароля возвращают `token`, `refreshToken`, `tokenType`, `expiresIn` и `user`. Access JWT действует 15 минут, refresh-токен действует 14 дней. Новый пароль хранится как BCrypt. Старые хеши обновляются при входе, когда пароль подходит под действующие ограничения.

При `user.mustChangePassword=true` можно получить профиль и сменить пароль. Остальные защищённые маршруты возвращают 403 до замены пароля. Учётная запись с блокировкой не может войти. После пяти неверных попыток для одного логина действует временное ограничение входа.

## Каталог услуг

- `GET /api/services` возвращает активные услуги. Администратор может передать `includeInactive=true`.
- `POST /api/services` и `PUT /api/services/{id}` доступны администратору. Поля запроса `name`, `price` и необязательное `active`. Чтобы отключить услугу, передайте `active: false`. Состав уже созданных заказов сохраняется.

## Заказы

Клиент видит свои активные заказы, редактирует состав своих заказов в статусе NEW и может отменить незавершённый заказ. Менеджер и администратор работают с заказами всех клиентов. Архивирование, восстановление, окончательное удаление, CSV и массовые операции доступны администратору.

| Метод и путь | Действие |
|---|---|
| `GET /api/orders` | Список заказов |
| `GET /api/orders/{id}` | Карточка с позициями |
| `POST /api/orders` | Создание со списком `items` |
| `PUT /api/orders/{id}` | Изменение переданных полей |
| `PATCH /api/orders/{id}/status` | Изменение статуса администратором. Поля `status` и `version` |
| `DELETE /api/orders/{id}` | Архивирование |
| `POST /api/orders/{id}/archive` | Архивирование по маршруту прежнего клиента |
| `POST /api/orders/{id}/restore` | Восстановление |
| `DELETE /api/orders/{id}/permanent` | Окончательное удаление |

В `{id}` можно передать UUID из поля `uuid` или числовой номер из `id`. Для изменения по UUID передайте `version` из карточки. Устаревшая версия возвращает 409. Маршрут изменения по числовому номеру принимает запросы прежнего React-клиента без версии и проверяет версию, если клиент её передаёт.

Пример создания администратором или менеджером:

```json
{
  "clientId": 1,
  "items": [{"serviceId": 2, "quantity": 1}],
  "description": "Согласовать время",
  "urgent": true,
  "tags": ["звонок"],
  "externalCode": "WEB-42"
}
```

Для клиента `clientId` берётся из учётной записи. Цена каждой позиции берётся из каталога при сохранении состава. Если внешний код не задан, система создаёт его автоматически. Приоритет равен `URGENT` при `urgent=true`, `HIGH` при сумме от 100 000 для остальных заказов и `NORMAL` в прочих случаях.

Фильтры списка и экспорта:

| Параметр | Значение |
|---|---|
| `search` | Часть имени, телефона, email, статуса, описания, внешнего кода или числовой номер |
| `status` | `NEW`, `IN_PROGRESS`, `COMPLETED`, `CANCELLED` |
| `clientId`, `serviceId` | Клиент для сотрудников, услуга из позиций заказа |
| `dateFrom`, `dateTo` | Дата создания в формате `YYYY-MM-DD`, границы включены |
| `minCost`, `maxCost` | Нижняя и верхняя границы суммы включительно, одинаковые значения задают точную сумму |
| `urgent`, `priority`, `tag` | Признак срочности, приоритет и точное имя тега |
| `archived` | `true`, `false` или `all`. Клиенту доступны активные заказы |
| `sortBy`, `sortDir` | `created_at`, `updated_at`, `id`, `status`, `total_cost` или `client_name`. Направление `ASC` или `DESC` |

`POST /api/orders/bulk` принимает `ids` и `action`. Действия `archive`, `restore`, `delete`, `setStatus` с полем `status`, `addTag` и `removeTag` с полем `tag`. Отчёт содержит `success`, `failed` и счётчики. Каждая запись обрабатывается в отдельной транзакции.

## Заметки

- `GET /api/orders/{id}/notes` возвращает заметки с автором и временем. Закреплённые заметки идут первыми.
- `POST /api/orders/{id}/notes` принимает `text` и необязательное `pinned`. Закреплять заметку может сотрудник.
- `PUT /api/orders/{id}/notes/{noteId}` редактирует заметку. `DELETE` по этому пути удаляет её. Оба действия доступны автору или администратору.
- Маршруты с `/comments` также поддерживаются.

## CSV

1. `POST /api/orders/import/preview?mode=NEW_ONLY` проверяет CSV из тела запроса с `Content-Type: text/csv`. Ответ содержит `validCount`, `invalidCount`, `errors` и `previewToken`.
2. `POST /api/orders/import/apply?mode=NEW_ONLY` принимает тот же файл и заголовок `X-CSV-Preview` со значением `previewToken`. Подтверждение действует 15 минут. Ответ содержит количество созданных, обновлённых и пропущенных строк.
3. `GET /api/orders/export` возвращает CSV с фильтрами и сортировкой из списка заказов. По умолчанию экспорт включает архив.

Режим `NEW_ONLY` создаёт записи с новыми внешними кодами. Режим `UPSERT` обновляет заказ с указанным `external_code` или создаёт его. Обязательные столбцы `external_code`, `client_id`, `total_cost`. Дополнительные столбцы `status`, `created_at`, `urgent`, `description`, `tags`. Теги разделяются символом `|`.

```csv
external_code;client_id;total_cost;status;urgent;description;tags
WEB-42;1;15000.00;NEW;true;Согласовать время;звонок|выезд
```

Прежний маршрут `POST /api/orders/import` поддерживает старые файлы без внешнего кода. Для нового процесса используйте проверку и применение.

## Администрирование

- `GET /api/admin/analytics` возвращает сводку, включая общее число заявок, активные, архивные, срочные, среднюю сумму и группировки по статусу, услугам и приоритету. Допустимы `from`, `to` и `topLimit`. Алиасы `/api/analytics` и `/api/analytics/summary`.
- `GET /api/admin/users` принимает фильтры `search`, `role`, `blocked` и параметры пагинации. `GET /api/admin/users/{id}` возвращает карточку.
- `POST /api/admin/users` принимает `login`, `fullName`, `role`, телефон клиента `phone` и необязательный `email`. Сгенерированный временный пароль выдаётся один раз администратору.
- `PUT /api/admin/users/{id}` принимает изменяемые поля `login`, `fullName`, `role`, `active` (или `blocked`), `phone` и `email`.
- `POST /api/admin/users/{id}/reset-password` отзывает сеансы пользователя и создаёт временный пароль. Опционально администратор может задать `newPassword`. Заданный пароль в ответе отсутствует.
- Маршруты `/api/users` доступны как алиасы. Поддерживаются `PUT /{id}/role` и `POST /{id}/block`, `POST /{id}/unblock`.
- `GET /api/admin/audit` принимает `userId`, `action`, `entityType`, `dateFrom`, `dateTo`, `search`, `page`, `limit`, `sortBy` и `sortDir`. Сортировка доступна по `createdAt`, `id`, `action` и `entityType`. Записи содержат время, автора, действие, идентификатор сущности, `entityUuid` и `correlationId`. Алиас `/api/audit`, список действий по `/api/audit/actions`.
