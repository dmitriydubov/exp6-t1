# Эксплуатация `subscription-billing`

Сводка конфигурации, таблиц реляционного хранилища, событий outbox и событий транзакционного аудита. Описание предметной модели и HTTP API приведено в [`README.md`](../README.md).

## Свойства конфигурации (`application.properties`)

| Свойство | Значение по умолчанию | Назначение |
|---|---|---|
| `spring.application.name` | `subscription-billing` | Имя сервиса в контексте Spring Boot |
| `spring.datasource.url` | `jdbc:h2:mem:billing;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1` | Встроенная БД H2 в режиме совместимости с PostgreSQL |
| `spring.datasource.driver-class-name` | `org.h2.Driver` | JDBC-драйвер хранилища |
| `spring.sql.init.mode` | `never` | Скрипты `schema.sql` не применяются: схему создаёт Flyway из `classpath:db/migration` |
| `billing.gateway.base-url` | `http://localhost:8099` | Адрес внешнего платёжного шлюза |
| `billing.gateway.connect-timeout` | `PT1S` | Таймаут соединения со шлюзом |
| `billing.gateway.read-timeout` | `PT2S` | Таймаут ответа шлюза |
| `billing.gateway.max-attempts` | `3` | Вызовов шлюза на одно списание или возврат: первый и повторы |
| `billing.gateway.initial-backoff` | `PT0.2S` | Пауза перед вторым вызовом; каждая следующая вдвое больше |
| `billing.gateway.currency` | `USD` | Валюта списаний |
| `billing.gateway.webhook-secret` | `${BILLING_GATEWAY_WEBHOOK_SECRET:local-dev-secret}` | Ключ HMAC-SHA256 подписи вебхуков шлюза |
| `billing.gateway.signature-tolerance` | `PT5M` | Допустимое расхождение времени подписи вебхука и часов сервиса |
| `billing.payments.stuck-after` | `PT15M` | Возраст платежа или возврата `PENDING`, после которого его проверяет сверка; больше длительности цепочки вызовов шлюза (с умолчаниями до 3 × (1 с + 2 с) + 0,6 с) |
| `billing.payments.reconcile-interval` | `PT1M` | Период фоновой сверки; первый прогон — через интервал после старта |
| `billing.outbox.publish-interval` | `PT1S` | Период фоновой публикации событий outbox |

Переменные окружения:

| Переменная | Назначение | По умолчанию |
|---|---|---|
| `BILLING_GATEWAY_WEBHOOK_SECRET` | Ключ подписи вебхуков платёжного шлюза; в эксплуатации задаётся обязательно, в логах, ответах и событиях не появляется | `local-dev-secret` |

Фоновые задачи (сверка и публикация outbox) идут по очереди на одном потоке автонастроенного планировщика и рассчитаны
на один экземпляр сервиса.

## Реляционная схема (миграции Flyway `src/main/resources/db/migration`)

Схему создаёт и версионирует Flyway (версия из BOM Spring Boot 4.0.7 — 11.14.1) при старте контекста; история
применённых версий — таблица `flyway_schema_history`. `V1__baseline.sql` — исходная схема сервиса, `V2__payments.sql` —
таблицы платежей, возвратов, outbox и событий вебхука. Применённую миграцию не правят: изменение схемы — новая версия.

| Таблица | Ключи и ограничения | Назначение |
|---|---|---|
| `plans` | `PRIMARY KEY (code)` | Каталог тарифных планов (`MONTHLY` / `ANNUAL`, базовая ставка за место, квота за место, ставка перерасхода) |
| `accounts` | `PRIMARY KEY (id)`, `UNIQUE (external_ref)` | Организации-клиенты и их статус (`ACTIVE`, `SUSPENDED`) |
| `subscriptions` | `PRIMARY KEY (id)`, `FOREIGN KEY (account_id, plan_code)`, поле `version` | Подписки, границы текущего периода `[period_start, period_end)` и версия оптимистической блокировки |
| `usage_records` | `PRIMARY KEY (id)`, `UNIQUE (subscription_id, idempotency_key)` | События потребления ресурсов с защитой от дублей |
| `invoices` | `PRIMARY KEY (id)`, `FOREIGN KEY (subscription_id, account_id)` | Выставленные счета (`RECURRING`, `OVERAGE`) и их статус (`OPEN`, `PAID`, `VOID`) |
| `invoice_lines` | `PRIMARY KEY (id)`, `FOREIGN KEY (invoice_id) ON DELETE CASCADE` | Строки счёта в порядке `line_order` |
| `audit_events` | `PRIMARY KEY (id)`, `UNIQUE (seq)` | Журнал доменных событий, записываемый в одной транзакции с изменением состояния |
| `payments` | `PRIMARY KEY (id)`, `UNIQUE (seq)`, `UNIQUE (invoice_id, idempotency_key)`, `FOREIGN KEY (invoice_id, account_id)`, индекс `(status, created_at)` | Платежи счетов через шлюз: сумма, возвращённая сумма, статус, `charge_id` шлюза, причина отказа, число вызовов |
| `refunds` | `PRIMARY KEY (id)`, `UNIQUE (seq)`, `UNIQUE (payment_id, idempotency_key)`, `FOREIGN KEY (payment_id)`, индекс `(status, created_at)` | Частичные возвраты платежей: сумма, статус, `gateway_refund_id`, причина отказа |
| `outbox_events` | `PRIMARY KEY (id)`, `UNIQUE (seq)`, индекс `(published_at, seq)` | Транзакционный outbox — договор с другими сервисами: `aggregate_type`, `aggregate_id`, `event_type`, `payload` (JSON), `created_at`, `published_at` (`NULL` до публикации) |
| `payment_gateway_events` | `PRIMARY KEY (event_id)` | Принятые события вебхука шлюза для дедупликации по `eventId` |

## События outbox

Событие пишется в той же транзакции, что и изменение состояния; фоновая задача раз в `billing.outbox.publish-interval`
берёт до 100 неопубликованных событий в порядке `seq`, передаёт их публикации (в этой версии — строка лога с `id`,
`seq`, `eventType`, `aggregateType`, `aggregateId` и `payload`) и ставит `published_at`. Сбой публикации останавливает
партию, следующий прогон начинает с этого события. Деньги в `payload` — строки с двумя знаками, моменты — ISO-8601 UTC.

| `event_type` | `aggregate_type`, `aggregate_id` | `payload` | Когда записывается |
|---|---|---|---|
| `INVOICE_PAID` | `INVOICE`, `invoiceId` | `{"invoiceId", "accountId", "subscriptionId", "paymentId", "amount", "paidAt"}` | Платёж `SUCCEEDED` оплатил счёт (ответ шлюза, вебхук или сверка); ручная оплата `pay` события не пишет |
| `PAYMENT_FAILED` | `PAYMENT`, `paymentId` | `{"paymentId", "invoiceId", "reason"}` | Платёж `FAILED`: `DECLINED:<код>`, `GATEWAY_REJECTED:<HTTP-код>`, `NOT_CHARGED` |
| `PAYMENT_REFUNDED` | `PAYMENT`, `paymentId` | `{"paymentId", "refundId", "amount", "refundedTotal"}` | Возврат `SUCCEEDED` |

## События аудита

| `entity_type` | `event_type` | Когда записывается |
|---|---|---|
| `ACCOUNT` | `ACCOUNT_CREATED` | Создание организации |
| `ACCOUNT` | `ACCOUNT_SUSPENDED` | Перевод активной организации в `SUSPENDED` |
| `ACCOUNT` | `ACCOUNT_ACTIVATED` | Возврат приостановленной организации в `ACTIVE` |
| `SUBSCRIPTION` | `SUBSCRIPTION_CREATED` | Оформление новой подписки |
| `SUBSCRIPTION` | `SUBSCRIPTION_PAUSED` | Приостановка активной подписки |
| `SUBSCRIPTION` | `SUBSCRIPTION_RESUMED` | Возобновление приостановленной подписки |
| `SUBSCRIPTION` | `SUBSCRIPTION_CANCELED` | Отмена подписки |
| `SUBSCRIPTION` | `PERIOD_CLOSED` | Закрытие расчётного периода и переход к следующему |
| `INVOICE` | `INVOICE_ISSUED` | Выпуск счёта (`RECURRING` или `OVERAGE`) |
| `INVOICE` | `INVOICE_PAID` | Оплата открытого счёта: ручная (`pay`) или платежом через шлюз |
| `INVOICE` | `INVOICE_VOIDED` | Аннулирование открытого счёта |
| `PAYMENT` | `PAYMENT_SUCCEEDED` | Платёж через шлюз перешёл в `SUCCEEDED`; `payload` — `invoiceId=…,amount=…,chargeId=…` |
| `PAYMENT` | `PAYMENT_REFUNDED` | Успешный возврат платежа; `payload` — `refundId=…,amount=…,refundedTotal=…` |
