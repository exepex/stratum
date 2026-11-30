# Web MVC: `stratum-starter-webmvc`

**Status: Built.** Every error a Spring MVC service sends can be the same
[RFC 9457 Problem Details](https://www.rfc-editor.org/rfc/rfc9457) JSON, with a code, the trace ID
and the correlation ID, and never a stack trace or an exception message. Browsers get an HTML page
with a reference to quote to support. Every log line of a request carries its method, route, path,
client IP and correlation ID, and each request writes one log line when it is answered. A request
can be given a time limit, answered with `503`, and a body size limit, answered with `413`.

A running service sets `stratum.backward-compatible=true` to keep its contract with its consumers:
errors that Spring answers then keep Spring Boot's body, and there is no default time or body size
limit. A new service leaves it unset, at `false`, and gets the standard from the start. See
[Backward-compatible mode](../../docs/modules/web-compatible-mode.md).

This page covers this starter only. The design both web starters share is in
[Web](../../docs/modules/web.md), and the reactive starter in
[WebFlux](../stratum-starter-webflux/README.md). How Stratum works as a whole is in the
[documentation](../../docs/README.md).

[← Documentation home](../../docs/README.md) · Property prefix: `stratum.web`

## What it does

Without it, each service decides what its errors look like. One sends Spring Boot's default JSON,
another a home-made shape, and a third leaks an exception message. Callers need special handling
per service, and support cannot find the failed request in the logs. With it, every error from
every service has the same body and carries the trace ID, so one search finds the request.

You keep writing controllers and exception handlers the usual way. Stratum only answers what your
own handlers leave.

## Add it

```xml
<dependency>
  <groupId>io.github.exepex.stratum</groupId>
  <artifactId>stratum-starter-webmvc</artifactId>
</dependency>
```

It brings Spring MVC on Tomcat, so do not add `spring-boot-starter-webmvc` as well. A reactive
service uses `stratum-starter-webflux` instead; never add both. The `stratum-starter-microservice`
and `stratum-starter-web-ui` bundles already include it. The version comes from Stratum's parent or
BOM ([installation](../../docs/getting-started/installation.md)).

The starter is on as soon as it is on the classpath; no line is needed. To turn it off, set in
`application.properties`:

```properties
stratum.web.enabled=false
```

or in `application.yml`:

```yaml
stratum:
  web:
    enabled: false
```

The trace and correlation IDs in error bodies and logs come from the
[observability starter](../stratum-starter-observability/README.md). Without it, there are no IDs,
and everything else works the same.

## What you get

### The error body

With `stratum.backward-compatible=true`, an error that Spring answers keeps Spring Boot's body
unless the consumer sends `Accept: application/problem+json`, so existing
consumers see no change. Errors with a code, timeouts and bodies too large always get the body
below. See [Backward-compatible mode](../../docs/modules/web-compatible-mode.md).

Stratum's body is sent with the media type `application/problem+json`:

```json
{
  "type": "about:blank",
  "title": "Conflict",
  "status": 409,
  "detail": "Order already exists: order 42",
  "code": "ORD-0001",
  "severity": "ERROR",
  "traceId": "4bf92f3577b34da6a3ce929d0e0e4736",
  "correlationId": "4bf92f3577b34da6a3ce929d0e0e4736"
}
```

A failed validation adds `details`, one entry per invalid field:

```json
{
  "type": "about:blank",
  "title": "Bad Request",
  "status": 400,
  "detail": "The request has invalid fields",
  "code": "SX-WEB-1001",
  "severity": "ERROR",
  "details": [
    { "field": "quantity", "message": "must be greater than or equal to 1" },
    { "field": "account", "message": "is not valid" }
  ],
  "traceId": "4bf92f3577b34da6a3ce929d0e0e4736",
  "correlationId": "4bf92f3577b34da6a3ce929d0e0e4736"
}
```

A validation message that quotes the rejected value, through `${validatedValue}` in the
annotation or in `ValidationMessages.properties`, is replaced with `is not valid`, so an IBAN or a
password typed into the wrong field never comes back in the body. A map key in a field path, which
the caller chose, is shown as `[*]`, as in `quantitiesByCustomer[*]`; list positions stay. Stratum's
body never holds a stack trace, an exception message, a class name or the request path,
whatever `spring.web.error.include-*` says.

### What each failure gets

| The request fails with | Status | `code` |
| --- | --- | --- |
| Your `StratumException`, its code mapped in `stratum.web.error.statuses` | the mapped status | your code, such as `ORD-0001` |
| Your `StratumException`, its code not mapped | `500` | your code |
| Your exception that implements [`FailureWithErrorCode`](../../docs/guides/error-codes.md#existing-exceptions-a-migration-path) | as a `StratumException` with its code | your code |
| `@Valid` on a body or form, or a constraint on a parameter | `400` | `SX-WEB-1001` |
| A body that is not valid JSON, or a parameter of the wrong type | `400` | `SX-WEB-1002` |
| A path nothing answers | `404` | `SX-WEB-1003` |
| Any other status, such as `405` or an exception annotated `@ResponseStatus` | that status | `SX-WEB-1004` |
| A database that is busy or too slow, such as a statement timeout, a wait for a pooled connection or a deadlock, outside backward-compatible mode ([details](../../docs/modules/web-database-errors.md)) | `503` | `SX-WEB-1010` |
| A request that conflicts with the stored data, outside backward-compatible mode: a duplicate key, or an `@Version` row changed meanwhile | `409` | `SX-WEB-1011` |
| A call of a Stratum HTTP client interface that failed and was not caught ([details](../../docs/guides/what-your-caller-learns.md)) | `500`; `504` or `503` for `SX-HTTPC-0001` to `SX-HTTPC-0003`; for your own code from the client's `errors`, the status `stratum.web.error.statuses` gives it | the call's code, such as `SX-HTTPC-0007` or your `ORD-0409` |
| Any other exception | `500` | `SX-WEB-1005`, with a fixed message |
| A request whose response had not started within its [time limit](#timeouts) | `503`, unless `stratum.web.error.statuses` maps `SX-WEB-1007` | `SX-WEB-1007` |
| A request whose body is larger than its [limit](#body-size-limit) | `413` | `SX-WEB-1008` |
| A request refused because its route already ran its `max-concurrent` requests, with the [resilience starter](../../docs/modules/resilience.md) | `503`, unless `stratum.web.error.statuses` maps `SX-RESILIENCE-0001`; with `Retry-After` | `SX-RESILIENCE-0001` |

The codes, with how to fix each, are in [Error and warning codes](../../docs/guides/error-codes.md#stratum-starter-webmvc-and-stratum-starter-webflux).

### What is logged

- A `StratumException`, or an exception that implements `FailureWithErrorCode`, with a `4xx`
  status: one WARN line with its code and message.
- A `StratumException` with a `5xx` status: one ERROR line with its stack trace. When its code has
  no status in `stratum.web.error.statuses`, the line says so, so a missing mapping shows up in
  testing.
- A database failure answered with `503` or `409`: one line with its stack trace, ERROR for the
  `503` and WARN for the `409`.
- A request the [resilience starter](../../docs/modules/resilience.md) refused: no line while
  `SX-RESILIENCE-0001` has a status; the request log line records it. With no status, it is
  logged as any code with no status.
- Any other exception: Spring and Tomcat log it at ERROR with its stack trace, as without Stratum.
- `400`, `404` and the other failures Spring answers itself are not logged, as in Spring Boot. To
  log Spring's reason, set `spring.mvc.log-resolved-exception=true`.

### The HTML error page

A browser, or any caller whose `Accept` header names `text/html`, gets a short page with the status
and a reference, which is the trace ID. That includes your `StratumException`, with its mapped
status. A user can quote it, and support finds the request in the logs:

```text
Not Found
The request could not be completed (status 404).
Reference: 4bf92f3577b34da6a3ce929d0e0e4736. Quote it to support so they can find what went wrong.
```

Your own error templates, such as `templates/error.html` or `templates/error/404.html`, win, and so
does a bean named `error`. `spring.web.error.whitelabel.enabled=false` turns the page off, as it
turns off Spring Boot's.

## Your own error handling

Your handlers always win. Stratum's resolver runs right after every `@ExceptionHandler` of yours
and answers only a failure with an error code that they leave. It runs before Spring MVC's
resolver for `@ResponseStatus`, so a code mapped in `stratum.web.error.statuses` wins over the
annotation, as on WebFlux:

```java
@RestControllerAdvice
class OrderErrorHandlers {

  @ExceptionHandler(RefundRefusedException.class)
  ProblemDetail refundRefused() {
    return ProblemDetail.forStatusAndDetail(HttpStatus.PAYMENT_REQUIRED, "The refund was refused");
  }
}
```

- **Your handler returns a `ProblemDetail`:** it is sent as you made it, and Stratum adds only
  `traceId`, `correlationId` and `instance` when it does not have them. Stratum sets its `instance`
  to the request path when you leave it empty, as Spring did before Spring Framework 7.1, in both
  modes; set it yourself if your paths can hold personal data.
- **Your handler returns any other body:** it is sent untouched.
- **Your handler handles `StratumException`, or your exception that implements
  `FailureWithErrorCode`, itself:** yours is used, and the mapping in `stratum.web.error.statuses`
  is not.

Your advice runs before Stratum's whether it has an `@Order` or not: Stratum's answer is a
`HandlerExceptionResolver` with the lowest precedence, which Spring MVC asks only after every
`@ExceptionHandler`.

## Request fields and the correlation ID

Every log line written while a request runs carries its `httpMethod`, `httpRoute`, `httpPath`,
`httpQuery`, `clientIp` and `userAgent`, on every thread the request's work runs on, such as an
`@Async` method. Device, OS and browser fields, and the client's country and city, are off until you
turn them on. The caller's `X-Correlation-Id` is used when its format is safe, sent back in the
response header and passed on to the services this one calls; when there is none, the trace ID is
the correlation ID. Each field, the client IP behind proxies and the settings are described in
[Web](../../docs/modules/web.md#request-fields-in-logs).

Each request also writes one log line when it is answered, such as
`GET /orders/{orderId} answered 200 in 12 ms`, with `httpStatus` and `durationMs` as fields. The
actuator's paths and static files write none. The headers you name, and the claims you list from the
caller's token when you turn it on, can be added to it; credentials never are. See
[Web](../../docs/modules/web.md#request-log).

Response times and error rates per API come from the observability starter's metrics. The SLA
dashboard recipe, with PromQL examples, is in [Web](../../docs/modules/web.md#sla-dashboards).

### A clean log context after each request

When each request ends, the module puts the server thread's logging context (SLF4J's MDC) back as
it was before the request, also after async and error dispatches. A field your handler puts with
`MDC.put` and forgets to remove, such as `customerId`, therefore never shows up in the next request
on that thread, or in the tasks that request hands to other threads.

When a request fails with an exception nothing handles, the fields stay until Tomcat has logged the
failure, so that line still names the request. The error page's dispatch then cleans them, or a
request listener when there is no error page. Jetty writes its line after the request ends, so on
Jetty that line has no request fields; nothing leaks there either.

## Timeouts

By default, each request has 10 seconds until its response starts, unless you set another limit.
While `stratum.backward-compatible` is `true`, a request has no time limit unless you set one. A request that runs out of time is answered with `503` and `SX-WEB-1007`, and the
service logs a WARN line. A response that has started, such as a stream, is never cut off, though
with a data starter its SQL statements still end by the limit
([downloads and streams](../../docs/modules/web-timeouts.md#downloads-and-streams)). Change
the limits in `application.properties`:

```properties
stratum.web.timeout.default-limit=5s
stratum.web.timeout.routes[/reports/**]=60s
```

or in `application.yml`:

```yaml
stratum:
  web:
    timeout:
      default-limit: 5s
      routes:
        "[/reports/**]": 60s
```

or for one API, which wins over both:

```java
@ResponseTimeout(60)
@GetMapping("/reports/{reportId}")
Report report(@PathVariable String reportId) {
  return reports.build(reportId);
}
```

When the time is up, Stratum interrupts the request's thread. A blocking call that honours
interrupts, such as the JDK's `HttpClient` or a socket on a virtual thread, stops, and the caller
gets `503`. A call that ignores interrupts, such as a database query waiting on its socket on a
platform thread, runs on, and the caller gets `503` when it ends; give each remote call a timeout
of its own. For a `Callable` or `DeferredResult`, the limit ends when the handler method returns.
An upload API answers only once it has read the whole body, so give it
`@ResponseTimeout(0)` or a long limit; see [Uploads](../../docs/modules/web-timeouts.md#uploads).
The details, with `0` for no limit and the status, are in [Response timeouts](../../docs/modules/web-timeouts.md).

## Body size limit

By default, each request body may have 256KB, unless you set another limit. While
`stratum.backward-compatible` is `true`, a request body has no size limit unless you set one. A
larger body is answered with `413` and `SX-WEB-1008`, and the service logs a WARN line. A body sent
without `Content-Length` is counted as it arrives and stopped at the limit, before it is held in
memory. Raise the limit for uploads by path, in `application.properties`:

```properties
stratum.web.body-limit.routes[/uploads/**]=20MB
```

or in `application.yml`:

```yaml
stratum:
  web:
    body-limit:
      routes:
        "[/uploads/**]": 20MB
```

or for one API, with `@RequestBodyLimit`, in megabytes unless you set another unit:

```java
@RequestBodyLimit(20)
@ResponseTimeout(0)
@PostMapping("/documents")
DocumentId upload(InputStream body) {
  return documents.store(body);
}
```

Spring Boot's own multipart limits, 1MB per file and 10MB per upload, apply as well, so a
multipart upload API also raises `spring.servlet.multipart.max-file-size` and `max-request-size`.
Forms and multipart uploads are checked by their `Content-Length` only. The details, with `0` for no limit, are in
[Request body size limit](../../docs/modules/web-body-limit.md).

## Map your codes to statuses

Throw a `StratumException` with your own [error code](../../docs/guides/error-codes.md#using-codes-in-your-service),
and map the code to its HTTP status. Write each code as it is, capitals and dashes included.

In `application.properties`:

```properties
stratum.web.error.statuses.ORD-0001=409
stratum.web.error.statuses.ORD-0002=503
```

In `application.yml`:

```yaml
stratum:
  web:
    error:
      statuses:
        ORD-0001: 409
        ORD-0002: 503
```

```java
throw new StratumException(OrderErrorCode.DUPLICATE_ORDER, "order " + orderId);
```

A status must be an error, from `400` to `599`. Any other value stops startup with `SX-CORE-1003`,
which names the property but not the code or the value.

## Properties

Every `stratum.web.*` key, and the Spring Boot keys this starter gives a default, are listed once,
for both web starters, in [Web → Properties](../../docs/modules/web.md#properties). Your IDE
completes each and shows its description.

## Configure in Java

The settings can also be set in Java, and Java wins over the files. The class receives the
settings from your files, with the defaults for anything unset:

```java
package com.acme.orders.config;

public class OrdersWebSettings implements WebPropertiesCustomizer {

  @Override
  public WebProperties customize(WebProperties properties) {
    return properties.toBuilder()
        .error(
            properties.error().toBuilder()
                .statuses(Map.of(OrderErrorCode.DUPLICATE_ORDER.getCode(), 409))
                .build())
        .build();
  }
}
```

List the class in `src/main/resources/META-INF/spring.factories`:

```properties
com.exepex.stratum.web.WebPropertiesCustomizer=com.acme.orders.config.OrdersWebSettings
```

It needs a public no-argument constructor. Declared as a `@Bean` instead, it stops startup with
`SX-CORE-1004`. To set the switch in Java, see
[default properties](../../docs/configuration/overriding-defaults.md#switches-shared-properties-and-spring-boot-properties-in-java).

## Customize

Each bean below is Stratum's only until you declare your own:

| Your bean | What it replaces |
| --- | --- |
| `WebProperties` | The web settings every bean above uses, worked out from `stratum.web.*` and your `WebPropertiesCustomizer` classes |
| `ErrorResponseFactory` | How every error body is made and how a `StratumException` is logged |
| `ErrorAttributes` | The body of failures outside your controllers, such as `404`; yours gets Spring Boot's error controller and HTML page as before |
| A `View` named `error` | The HTML error page |
| `FailureWithErrorCodeResolver` or `ErrorBodyAdvice` | The answer to `StratumException` and `FailureWithErrorCode`, or the advice that adds the IDs, the request path as `instance` and the media type |
| A bean named `stratumRequestIdsFilter` | The filter that keeps each request's IDs for its error page, which runs after tracing has ended |
| A bean named `stratumRequestFieldsFilter` or `stratumCorrelationIdFilter` | The filter that puts the request fields in the logging context, or the one that returns the correlation ID in the response header |
| A bean named `stratumCorrelationIdBaggageFilter` | The filter that writes a caller's correlation ID into the request's baggage before tracing reads it |
| A bean named `stratumMdcCleanupFilter` | The filter that cleans the logging context when each request ends |
| A bean named `stratumMdcCleanupListener` | The listener that cleans it after a failed request, once the server has logged the failure |
| A bean named `stratumRequestLogFilter` or `RequestLogWriter` | The filter that writes each request's log line, or what the line holds |
| `RequestRouteInterceptor` | What puts the matched route in the logging context |
| `RequestBodyLimits`, a bean named `stratumRequestBodyLimitFilter`, or `RequestBodyLimitInterceptor` | How each request's body size limit is chosen, the filter that counts the body, or what applies `@RequestBodyLimit` and checks `Content-Length` |
| `ResponseTimeouts`, a bean named `stratumResponseTimeoutFilter`, or `ResponseTimeoutInterceptor` | How each request's time limit is chosen, the filter that answers a request that ran out of time, or what applies `@ResponseTimeout` |
| `RequestFieldsReader`, `CorrelationIdChooser` or `RequestFieldsPropagation` | How the fields are read, how the correlation ID is chosen, or how the fields follow the request across threads |
| `RequestTimeLeft` | How the time left of the current request is read; the data starter reads it to end statements before the request's limit ([read the time left](../../docs/modules/web-timeouts.md#read-the-time-left)) |

Stratum's error auto-configuration is ordered before Spring Boot's `ErrorMvcAutoConfiguration`, because its
error attributes and HTML error page replace Spring Boot's. Your own beans are registered first, and Stratum's back off.
A company framework's auto-configuration that declares no order runs after Stratum's error
auto-configuration, so both beans of each type are created. The company's bean wins: it is the one
injected, and Stratum's bean, a fallback, is created but not used.

## Switch it on or off

The module is on when the starter is on the classpath; leaving `stratum.web.enabled` unset, or
empty, is the same as `true`. With `stratum.web.enabled=false`, the service runs on plain
Spring MVC, with Spring Boot's own error handling.

Shutdown is graceful, as in Spring Boot (`server.shutdown=graceful`): requests already running get up
to 30 seconds to finish. Stratum does not change it; set `spring.lifecycle.timeout-per-shutdown-phase`
to change the wait.

## Troubleshooting

| What you see | Why, and the fix |
| --- | --- |
| Your code is answered with `500`, and the log says it has no status | Add the code to `stratum.web.error.statuses`. |
| A request runs far past its time limit before it is answered with `503` | A call in it ignores interrupts, such as a query waiting on its socket. Set a timeout on that call, such as the database's query timeout. |
| The body has no `traceId` | Tracing is off. Add the observability starter, and leave `stratum.observability.enabled` unset or `true`. |
| A failure gets Spring Boot's default body | The module is off, or the service declares its own `ErrorAttributes` bean. |
| Your handler is not used for an exception | Another advice handles it first. Advice runs in `@Order` order; Stratum's runs last. |
| A bad `@RequestParam` gets `500` instead of `400` | The controller class has `@Validated`, which makes Spring check parameters its old way, as in plain Spring Boot. Remove `@Validated` from the class; Spring MVC checks constraints on parameters without it. |
| Spring's own failures, such as an invalid body, get a body without `code`, and with the request path as `instance` | The service sets `spring.mvc.problemdetails.enabled=true`, so Spring's own handler answers them before Stratum's. Remove the property, which is off by default, to get Stratum's body. |
