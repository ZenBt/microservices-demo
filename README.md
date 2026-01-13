# Microservices Demo  
## Система бронирования отелей

Демонстрационный многомодульный проект распределённого приложения на базе **Spring Boot / Spring Cloud**, иллюстрирующий основные подходы к построению микросервисной архитектуры.

## Состав системы

В систему входят следующие сервисы:

- **API Gateway** (Spring Cloud Gateway)  
  Единая точка входа, маршрутизация запросов, проксирование JWT.

- **Booking Service**  
  - JWT-аутентификация и авторизация  
  - Управление бронированиями  
  - Двухшаговая согласованность и компенсации  

- **Hotel Management Service**  
  - CRUD-операции над отелями и номерами  
  - Учёт доступности  
  - Агрегации по загруженности и популярности номеров  

- **Eureka Server**  
  Реестр сервисов и механизм динамического обнаружения.

Все сервисы используют встроенную БД **H2**.  
Взаимодействие между сервисами реализовано через последовательность **локальных транзакций** (без распределённых XA-транзакций).

## Основные возможности

- Регистрация и аутентификация пользователей (JWT)
- Создание бронирований с двухшаговой моделью согласованности:
  - `PENDING → CONFIRMED`
  - компенсация с переходом в `CANCELLED` при ошибках
- Идемпотентность запросов по `requestId`
- Повторы удалённых вызовов с экспоненциальной задержкой и таймаутами
- Подсказки по выбору номера:
  - сортировка по `timesBooked`, затем по `id`
- Администрирование:
  - пользователи (Booking Service)
  - отели и номера (Hotel Service)
- Агрегации:
  - популярность номеров по `timesBooked`
- Сквозная корреляция запросов через заголовок `X-Correlation-Id`

## Архитектура и порты

| Компонент        | Порт |
|------------------|------|
| Eureka Server    | 8761 |
| API Gateway      | 8080 |
| Hotel Service    | 0 (случайный, регистрируется в Eureka) |
| Booking Service  | 0 (случайный, регистрируется в Eureka) |

Gateway маршрутизирует запросы к сервисам по `serviceId` через Eureka и проксирует заголовок `Authorization` (JWT).

## Требования

- Java 17+
- Maven 3.9+

## Сборка и запуск

### 1. Запуск Eureka Server
```bash
mvn -pl eureka-server spring-boot:run
```

### 2. Запуск API Gateway
```bash
mvn -pl api-gateway spring-boot:run
```

### 3. Запуск Hotel и Booking Service
```bash
mvn -pl hotel-service spring-boot:run
mvn -pl booking-service spring-boot:run
```

После старта сервисы автоматически зарегистрируются в Eureka:  
`http://localhost:8761`

## Конфигурация JWT

Для демонстрационных целей используется симметричный HMAC-ключ.

Параметр:
```yaml
security.jwt.secret
```

Файлы конфигурации:
- `api-gateway/src/main/resources/application.yml`
- `hotel-service/src/main/resources/application.yml`
- `booking-service/src/main/resources/application.yml`

Значение по умолчанию: `dev-secret-please-change`

Для production-среды рекомендуется заменить секрет и/или использовать OAuth2 / Keycloak.

## Основные эндпойнты (через Gateway)

### Аутентификация
- `POST /auth/register`
- `POST /auth/login`

### Бронирования
- `GET /bookings`
- `POST /bookings`
- `GET /bookings/suggestions`
- `GET /bookings/all` (admin)

### Пользователи (admin)
- `GET /admin/users`
- `GET /admin/users/{id}`
- `PUT /admin/users/{id}`
- `DELETE /admin/users/{id}`

### Отели и номера
- `GET /hotels`, `GET /hotels/{id}`
- `POST /hotels`, `PUT /hotels/{id}`, `DELETE /hotels/{id}`
- `GET /rooms/{id}`
- `POST /rooms`, `PUT /rooms/{id}`, `DELETE /rooms/{id}`

### Управление доступностью
- `POST /rooms/{id}/hold`
- `POST /rooms/{id}/confirm`
- `POST /rooms/{id}/release`

### Статистика
- `GET /stats/rooms/popular`

## Согласованность и надёжность

- Локальные транзакции (`@Transactional`)
- Двухшаговый процесс бронирования:
```
PENDING → HOLD → CONFIRM → CONFIRMED
             ↘ RELEASE → CANCELLED
```
- Идемпотентность по `requestId`
- Повторы и таймауты (`WebClient`)
- Сквозная корреляция через `X-Correlation-Id`

## Swagger / OpenAPI

- Booking Service: `http://localhost:<booking-port>/swagger-ui.html`
- Hotel Service: `http://localhost:<hotel-port>/swagger-ui.html`
- API Gateway: `http://localhost:8080/swagger-ui.html`

## Тестирование

Запуск всех тестов:
```bash
mvn -q -DskipTests=false test
```

## Ограничения и развитие

- Упрощённые модели (учебный проект)
- Возможные улучшения:
  - версионирование и блокировки БД
  - Keycloak / OAuth2
  - Resilience4j
  - централизованное логирование и трассировка

---
