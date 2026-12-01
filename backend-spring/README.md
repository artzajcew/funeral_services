# «Память» — backend КР №3

Spring Boot REST API бюро ритуальных услуг. Заказы принадлежат клиентам и содержат позиции из каталога услуг. Доступ разграничен между CLIENT, MANAGER и ADMIN. Backend хранит данные в PostgreSQL, а Flyway создаёт и обновляет схему.

## Запуск через Docker Compose

1. Скопируйте `.env.example` в `.env`. Заполните `POSTGRES_PASSWORD`, `MEMORY_JWT_SECRET` (не менее 32 байт) и `BOOTSTRAP_ADMIN_PASSWORD`.
2. Запустите Docker Desktop и выполните из папки проекта:

   ```bash
   docker compose up --build -d --wait
   ```
3. Войдите с `BOOTSTRAP_ADMIN_LOGIN` и настройте новый пароль через `POST /api/auth/password`. До смены временного пароля администратор может войти и открыть профиль.

| Что | Адрес по умолчанию |
|---|---|
| REST API | http://localhost:8080/api |
| Swagger UI | http://localhost:8080/swagger-ui.html |
| OpenAPI JSON | http://localhost:8080/v3/api-docs |
| Health | http://localhost:8080/actuator/health |
| PostgreSQL | `localhost:55432` |

При первом запуске рабочая база пуста. Администратор может добавить услуги и создать учётную запись клиента. Для демонстрации с готовыми примерами используйте профиль `demo`. Обычный `docker compose down` сохраняет данные PostgreSQL в томе.

## Демо и тесты

Нужны JDK 21 или новее и Maven 3.9 или новее.

```bash
mvn clean package
java -jar target/backend-1.0.0.jar --spring.profiles.active=demo
```

Демо хранит данные в памяти до остановки процесса. Тестовые учётные записи `admin / admin123`, `manager / manager123` и `petrov / 123456` предназначены для этого профиля.

```bash
# JUnit: запуск контекста, пароли, JWT/refresh, приоритет, фильтры, UUID и версии
mvn test
# HTTP-регрессия. Запустите её на свежем экземпляре demo
python3 tests/test_api.py http://localhost:8080/api
```

## Подключение существующей базы проекта

Сделайте резервную копию. Для базы с исходной схемой из `db/schema.sql`, на которой Flyway ещё не запускался, установите `SPRING_FLYWAY_BASELINE_ON_MIGRATE=true` на первый запуск. Flyway отметит исходную схему версией 1 и применит миграцию 2 с сохранением записей. Это предполагает точное соответствие исходной схеме. После первого запуска уберите настройку. Для нового PostgreSQL она не требуется.

При запуске вне Docker подключение задаётся через `MEMORY_DB_URL`, `MEMORY_DB_USER` и `MEMORY_DB_PASSWORD`. Миграции находятся в `src/main/resources/db/migration`.

## Контракт API

[Эндпоинты и форматы запросов](docs/API.md) описывают авторизацию, UUID и версии, архив, заметки, фильтры, CSV, аналитику, пользователей и аудит.
