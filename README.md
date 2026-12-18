# subscription-billing

Сервис биллинга подписок и квот потребления для корпоративных клиентов: тарифные планы, организации, жизненный цикл
подписок, идемпотентный приём событий потребления, выставление счетов, оплата счетов через внешний платёжный шлюз с
частичными возвратами, транзакционный outbox событий и транзакционный аудит.

Стек: Java 21, Gradle 8.14 (`./gradlew`), Spring Boot 4.0.7, Spring JDBC (`JdbcClient`), H2 (режим PostgreSQL), Flyway 11.14,
JUnit 6.

```bash
./gradlew test
./gradlew bootRun
```

Эксплуатационные параметры, схема таблиц, события outbox и перечень событий аудита описаны в
[`docs/operations.md`](docs/operations.md).

## Пакеты `com.example.billing`

| Пакет | Назначение | Разрешённые зависимости |
|---|---|---|
| `domain` | `Money`, `Plan`, `Account`, `Subscription`, `UsageRecord`, `Invoice`, `AuditEvent`, `SubscriptionPolicy`, `InvoiceCalculator` | нет |
| `domain` (платежи) | `Payment`, `Refund`, `ChargeVerdict`, `RefundVerdict`, `GatewayEvent`, `OutboxEvent`, `PaymentTransitions`, `RefundTransitions`, `PaymentEvents` | нет |
| `application` | транзакционные сервисы, порты хранилищ, валидация входа, `BillingException` | `domain` |
| `application` (платежи) | оркестраторы `PaymentService`, `RefundService`, `ReconciliationService` со `StuckOperationResolver`, `WebhookService` без транзакции; шаги записи `PaymentOpening`, `PaymentSettlement`, `RefundOpening`, `RefundSettlement`, `WebhookIntake` с `@Transactional`; вызовы шлюза с повторами `GatewayCalls` и `GatewayRetrier`; чтение `PaymentQueries`; подпись `WebhookSignature`; outbox `OutboxWriter`, `OutboxPublisher`; порты шлюза, ожидания и публикации | `domain` |
| `adapter.persistence` | SQL-репозитории на `JdbcClient` поверх схемы миграций Flyway | `application`, `domain` |
| `adapter.gateway` | клиент шлюза на `RestClient` с таймаутами и разбором ответов, разбор тела вебхука | `application`, `domain` |
| `adapter.scheduling` | фоновые задачи сверки и публикации outbox, пауза между вызовами шлюза | `application` |
| `adapter.outbox` | публикация событий outbox в лог сервиса | `application`, `domain` |
| `adapter.web` | HTTP-контроллеры, JSON-представления, маппинг ошибок | `application`, `domain` |
| `config` | сборка бинов инфраструктуры (`Clock`, `IdGenerator`, репозитории) и сервисов | `adapter`, `application`, `domain` |

## Инварианты и соглашения

- Деньги хранятся в `Money` (`NUMERIC(14, 2)`), всегда два десятичных знака, округление `HALF_EVEN`. В JSON денежные поля передаются строкой `"120.50"`; значения с числом дробных знаков больше двух отвергаются.
- Время читается только через бин `Clock` (UTC). Расчётный период подписки — полуинтервал дат `[periodStart, periodEnd)` в UTC: один календарный месяц для `MONTHLY` и один год для `ANNUAL`.
- У активной организации (`AccountStatus.ACTIVE`) одновременно допускается не более одной неотменённой подписки (`ACTIVE` или `PAUSED`).
- Стоимость периода по тарифу составляет `seats × basePrice`, включённая квота периода — `seats × includedUnits`. При создании подписки в той же транзакции выпускается счёт `RECURRING` в статусе `OPEN`.
- Приём потребления идемпотентен по паре `(subscriptionId, idempotencyKey)`: первая запись возвращает `201` (`replayed: false`), повтор с теми же `metric`, `units`, `recordedAt` — `200` (`replayed: true`), повтор с другими параметрами — `409 IDEMPOTENCY_CONFLICT`.
- Закрытие периода (`close-period`) доступно для `ACTIVE`-подписки при `today >= periodEnd` (UTC): при `usedUnits > seats × includedUnits` выпускается счёт `OVERAGE`, период подписки сдвигается вперёд с проверкой оптимистической версии `version`, выпускается счёт `RECURRING` следующего периода.
- Любой отказ возвращается в формате `{"error": "<КОД>", "detail": "<подробность>"}`: `400 VALIDATION` (`detail` — имя поля или `body`), `401` отказ подписи вебхука, `404 NOT_FOUND`, `409` конфликт уникальности или версии, `422` нарушение бизнес-правила.
- Временная ошибка БД (таймаут блокировки строки, конфликт параллельной транзакции) — `409 CONCURRENT_MODIFICATION`, `detail` — `transaction`.
- Платёж счёта — всегда на полный `total`, идемпотентен по паре `(invoiceId, idempotencyKey)`: новый платёж — `201` (итог известен) или `202` (`PENDING`), повтор — `200` с текущим состоянием и `replayed: true`, шлюз повторно не вызывается. Одновременно у счёта не больше одного платежа `PENDING`; пока он есть, ручные `pay` и `void` отвечают `409 PAYMENT_IN_PROGRESS`.
- Платёж записывается `PENDING` в своей транзакции до вызова шлюза; вызов шлюза идёт вне транзакции БД, с таймаутами и повторами после временной ошибки (`429`, `5xx`, таймаут, отказ соединения, нечитаемый ответ) с паузой `initial-backoff × 2^(n−1)` перед `n+1`-м вызовом, всего не больше `max-attempts`. Итог (`SUCCEEDED` с оплатой счёта, `FAILED`, `PENDING` с `chargeId`) записывается одной транзакцией: платёж, счёт, outbox и аудит. Исчерпанные повторы оставляют платёж `PENDING` — его закрывает вебхук или сверка.
- Каждая транзакция, которая меняет счёт или решает судьбу его платежа, начинает с блокировки строки счёта (`SELECT … FOR UPDATE`); переход из `PENDING` условный (`… AND status = 'PENDING'`), поэтому ответ шлюза, вебхук и сверка меняют статус платежа один раз, а у счёта не больше одного события `INVOICE_PAID`.
- Вебхук шлюза принимается только с подписью `Gateway-Signature: t=<секунды Unix>,v1=<HMAC-SHA256 по "<t>.<сырое тело>">` в пределах `signature-tolerance` от часов сервиса; подпись проверяется до разбора тела, сравнение — за постоянное время. Событие хранится по `eventId`: повторная доставка — `DUPLICATE` без изменений.
- Изменение состояния платежа и возврата пишет событие в таблицу `outbox_events` в той же транзакции; фоновая задача публикует события в порядке `seq` и ставит `published_at` (доставка «хотя бы один раз»).
- Возврат — частичный, идемпотентен по `(paymentId, idempotencyKey)`, сумма сравнивается как деньги (`30` и `30.00` совпадают). Создание возврата блокирует строку платежа: сумма успешных и ожидающих возвратов не превышает сумму платежа и под параллельными запросами. Счёт после возврата остаётся `PAID`.
- Сверка проверяет платежи и возвраты `PENDING` старше `stuck-after` запросом статуса в шлюзе (один вызов на запись за прогон) — по расписанию раз в `reconcile-interval` и через `POST /api/payments/reconcile`.

## HTTP API

| Метод и путь | Запрос | Ответ и коды отказа |
|---|---|---|
| `POST /api/plans` | `{"code", "name", "tier", "cycle", "basePrice", "includedUnits", "overageUnitPrice"}` | `201` тариф; `409 DUPLICATE_PLAN_CODE` |
| `GET /api/plans?activeOnly=false` | — | `200` список тарифов |
| `GET /api/plans/{code}` | — | `200` тариф; `404 NOT_FOUND` |
| `POST /api/plans/{code}/deactivate` | — | `200` деактивированный тариф |
| `POST /api/accounts` | `{"externalRef", "name"}` | `201` организация; `409 DUPLICATE_EXTERNAL_REF` |
| `GET /api/accounts/{accountId}` | — | `200` организация; `404 NOT_FOUND` |
| `POST /api/accounts/{accountId}/suspend` | — | `200` организация (`SUSPENDED`) |
| `POST /api/accounts/{accountId}/activate` | — | `200` организация (`ACTIVE`) |
| `GET /api/accounts/{accountId}/invoices` | — | `200` счета организации по времени выпуска |
| `POST /api/subscriptions` | `{"accountId", "planCode", "seats", "startDate"}` | `201` `{"subscription", "initialInvoice"}`; `409 ACTIVE_SUBSCRIPTION_EXISTS`; `422 ACCOUNT_SUSPENDED`, `PLAN_INACTIVE` |
| `GET /api/subscriptions/{subscriptionId}` | — | `200` подписка |
| `POST /api/subscriptions/{subscriptionId}/pause` | — | `200` подписка; `422 SUBSCRIPTION_NOT_ACTIVE` |
| `POST /api/subscriptions/{subscriptionId}/resume` | — | `200` подписка; `422 SUBSCRIPTION_NOT_PAUSED` |
| `POST /api/subscriptions/{subscriptionId}/cancel` | — | `200` подписка; `422 SUBSCRIPTION_ALREADY_CANCELED` |
| `POST /api/subscriptions/{subscriptionId}/close-period` | — | `200` `{"subscription", "renewalInvoice", "overageInvoice"}`; `422 SUBSCRIPTION_NOT_ACTIVE`, `PERIOD_NOT_ENDED` |
| `POST /api/subscriptions/{subscriptionId}/usage` | `{"idempotencyKey", "metric", "units", "recordedAt"}` | `201` новая запись / `200` повтор; `409 IDEMPOTENCY_CONFLICT`; `422 SUBSCRIPTION_NOT_ACTIVE`, `USAGE_OUTSIDE_PERIOD` |
| `GET /api/subscriptions/{subscriptionId}/usage` | — | `200` записи потребления подписки |
| `GET /api/subscriptions/{subscriptionId}/quota` | — | `200` снимок квоты текущего периода |
| `GET /api/invoices/{invoiceId}` | — | `200` счёт со строками |
| `POST /api/invoices/{invoiceId}/pay` | — | `200` оплаченный счёт (`PAID`); `409 PAYMENT_IN_PROGRESS` (`detail` — `id` платежа `PENDING`); `422 INVOICE_NOT_OPEN` |
| `POST /api/invoices/{invoiceId}/void` | — | `200` аннулированный счёт (`VOID`); `409 PAYMENT_IN_PROGRESS` (`detail` — `id` платежа `PENDING`); `422 INVOICE_NOT_OPEN` |
| `GET /api/audit-events?entityType=…&entityId=…` | — | `200` события аудита сущности в порядке записи |
| `POST /api/invoices/{invoiceId}/payments` | `{"idempotencyKey"}` | `201` платёж с итогом / `202` платёж `PENDING` / `200` повтор; `404 NOT_FOUND`; `409 PAYMENT_IN_PROGRESS`; `422 INVOICE_NOT_OPEN` |
| `GET /api/invoices/{invoiceId}/payments` | — | `200` платежи счёта в порядке создания; `404 NOT_FOUND` |
| `GET /api/payments/{paymentId}` | — | `200` платёж `{"id", "invoiceId", "accountId", "amount", "refundedAmount", "status", "chargeId", "failureReason", "attempts", "createdAt", "updatedAt", "replayed"}`; `404 NOT_FOUND` |
| `POST /api/payments/{paymentId}/refunds` | `{"idempotencyKey", "amount"}` | `201` возврат с итогом / `202` возврат `PENDING` / `200` повтор; `404 NOT_FOUND`; `409 IDEMPOTENCY_CONFLICT`; `422 PAYMENT_NOT_REFUNDABLE`, `REFUND_EXCEEDS_PAYMENT` (`detail` — остаток) |
| `GET /api/payments/{paymentId}/refunds` | — | `200` возвраты платежа `{"id", "paymentId", "amount", "status", "gatewayRefundId", "failureReason", "createdAt", "updatedAt", "replayed"}` в порядке создания; `404 NOT_FOUND` |
| `POST /api/payments/reconcile` | — | `200` `{"checked", "succeeded", "failed", "stillPending"}` |
| `POST /api/payment-gateway/webhooks` | заголовок `Gateway-Signature`; `{"eventId", "type", "chargeId", "merchantReference", "occurredAt", "declineCode"}` | `200` `{"eventId", "outcome"}`: `APPLIED`, `DUPLICATE`, `UNKNOWN_PAYMENT`, `ALREADY_FINAL`; `400 VALIDATION`; `401 INVALID_SIGNATURE`, `STALE_SIGNATURE` |
