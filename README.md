# Tarantool gRPC Service

gRPC-сервис на Java для работы с хранилищем ключ-значение на базе Tarantool 3.2.

## Описание

Сервис реализует пять операций над KV-хранилищем через gRPC API:

| Метод | Описание |
|---|---|
| `put(key, value)` | Сохраняет запись. Если ключ уже существует — перезаписывает значение |
| `get(key)` | Возвращает значение по ключу. Если ключ не найден — статус `NOT_FOUND` |
| `delete(key)` | Удаляет запись по ключу. Если ключ не найден — статус `NOT_FOUND` |
| `range(key_since, key_to)` | Стримит пары ключ-значение в заданном диапазоне |
| `count()` | Возвращает общее количество записей в хранилище |

Данные хранятся в спейсе `KV` со схемой:
```lua
{ name = 'key',   type = 'string' }
{ name = 'value', type = 'varbinary', is_nullable = true }
```

## Технологии

- **Java 21**
- **Spring Boot 3.2**
- **gRPC / Protocol Buffers**
- **Tarantool 3.2** — хранилище данных
- **tarantool-java-sdk 1.5.0** — клиент для работы с Tarantool
- **Docker / Docker Compose** — запуск Tarantool

## Архитектура

```
gRPC Client
    │
    ▼
KVGrpcService         — принимает proto-запросы, формирует proto-ответы
    │
    ▼
KVRepository          — инкапсулирует работу с Tarantool (insert, select, delete)
    │
    ▼
TarantoolBoxClient    — iproto-соединение с Tarantool (tarantool-java-sdk)
    │
    ▼
Tarantool space KV    — { key: string, value: varbinary nullable }
```

**Ключевые решения:**
- `replace()` вместо `insert()` для операции `put` — автоматически перезаписывает существующий ключ
- Keyset-пагинация (итераторы `GE` → `GT`) для `range` — корректно работает при 5 000 000 записей
- `null`-значения в поле `value` поддерживаются через `optional bytes` в proto-схеме
- `count()` реализован через Lua-функцию `kv_count()` на стороне Tarantool — использует индекс и работает эффективно на больших объёмах данных

## Требования для запуска

- **Docker Desktop** (или Docker Engine) — для запуска Tarantool и для запуска тестов
- **JDK 21**
- **Maven 3.8+**

## Запуск

### 1. Запуск Tarantool

Контейнер с Tarantool запускается из папки `docker`:

```bash
cd docker
docker compose up -d
```

Tarantool будет доступен на порту `3301`. При старте автоматически создаётся спейс `KV` с нужной схемой и индексом.

### 2. Запуск сервиса

```bash
./mvnw spring-boot:run
```

gRPC-сервер запустится на порту `9090`.

## Тестирование

В проекте написаны два вида тестов.

**Unit-тесты** (`KVGrpcServiceTest`) — тестируют gRPC-слой в изоляции, репозиторий мокируется. Проверяют маппинг proto ↔ Java, обработку `null`-значений и корректность gRPC-статусов. Docker не требуется.

**Интеграционные тесты** (`KVRepositoryIntegrationTest`) — поднимают Tarantool через Testcontainers и тестируют репозиторий против живой БД. Проверяют все операции включая `null`-значения, keyset-пагинацию в `range` и подсчёт записей.

> ⚠️ Для запуска интеграционных тестов необходим запущенный **Docker**.

```bash
# Запуск всех тестов
./mvnw test
```

## Конфигурация

Параметры подключения к Tarantool задаются в `src/main/resources/application.yml`:

```yaml
grpc:
  server:
    port: 9090
 
tarantool:
  host: localhost
  port: 3301
  user: spider
  password: spider
```