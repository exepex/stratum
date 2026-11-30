# Overriding defaults

**Status: Partly built.** [Level 1](#level-1-change-a-value) is built: properties, and the
[Java configuration](#set-the-same-values-in-java) of `stratum-core`, which the logging,
observability and web modules use. [Level 2](#level-2-adjust-a-bean-with-a-customizer) works for the
customizers its table marks as working today. [Levels 3](#level-3-replace-a-bean) and
[4](#level-4-turn-a-module-off) work for every built module. Stratum's defaults suit
most services, but never all of them. This page shows the four ways to change what Stratum does,
from the lightest touch to the strongest.

[← Documentation home](../README.md)

| Level | You want to | You do | Effort |
| --- | --- | --- | --- |
| 1 | Change a value | Set a property, or the same value in Java | One line, or a small class |
| 2 | Adjust a bean Stratum built | Declare a customizer bean | A few lines |
| 3 | Replace a bean entirely | Declare your own bean of the same type | You own that bean from now on |
| 4 | Turn a module off | `stratum.<module>.enabled=false` | One line |

Always use the **lowest level that solves your problem**. Each level up means more code that your
team maintains instead of Stratum.

## Level 1: change a value

Every default is a property. Find it on the module page or in the
[Configuration reference](reference.md), then set it:

```yaml
stratum:
  http-client:
    defaults:
      read-timeout: 10s
  logging:
    redaction:
      extra-keys:
        - iban
        - date-of-birth
```

```properties
stratum.http-client.defaults.read-timeout=10s
stratum.logging.redaction.extra-keys=iban,date-of-birth
```

### Set the same values in Java

Every value you can set in a file you can also set in Java code. This suits a service whose
configuration files would otherwise grow too large, or a value worked out in code. When a value is
set in both places, **the Java value wins**.

Each module with `stratum.<module>.*` settings besides its switch binds them to one settings type, a
Java record with a builder, and has a customizer interface for it, such as `LoggingPropertiesCustomizer` for
`LoggingProperties`. To set values in Java, write a class that implements that interface. It
receives the settings already read from your files, with Stratum's defaults for anything you did
not set, and returns the settings the module should use. Call `toBuilder()` on what it receives,
change only what you need, and `build()`: every other value is kept.

The customizer is a plain class, not a bean. List it in your service's
`src/main/resources/META-INF/spring.factories`, under the interface's name. Spring Boot reads that
file at the very start, so the same customizer works for a module that needs its settings before
any bean exists, such as logging, and for every other module.

The same values, set three ways, for the logging module:

```properties
stratum.logging.format=gelf
stratum.logging.max-field-length=32KB
```

```yaml
stratum:
  logging:
    format: gelf
    max-field-length: 32KB
```

```java
package com.acme.orders.config;

public class OrdersLoggingSettings implements LoggingPropertiesCustomizer {

  @Override
  public LoggingProperties customize(LoggingProperties properties) {
    return properties.toBuilder()
        .format(LogFormat.GELF)
        .maxFieldLength(DataSize.ofKilobytes(32))
        .build();
  }
}
```

```properties
# src/main/resources/META-INF/spring.factories
com.exepex.stratum.logging.LoggingPropertiesCustomizer=com.acme.orders.config.OrdersLoggingSettings
```

With all three in place, the module uses the values from the Java class. To set only the field
length in Java and keep the format from your files, leave the format out. Several classes go on
one line, separated by commas.

Rules that apply to every module:

- Several customizers for the same settings run in `@Order` order. Each receives the result of the
  one before, so the last one wins.
- A customizer needs a public constructor with no arguments. A module may read its settings in
  more than one phase of startup, so a customizer may run more than once. It must return the same
  settings every time and have no side effects: no file, clock, random value or remote flag may
  change what it returns.
- A customizer must not return `null`. To leave the settings unchanged, return what it received.
  A `null` stops the application at startup with a message naming the customizer.
- The settings are checked once, after your customizers have run. So a customizer can correct or
  supply a value the files leave invalid or unset. A bad value from either place stops the
  application at startup. The message names the property key and the rule it breaks, never the
  value, which might be a secret.
- A customizer declared as a `@Bean` would be ignored, so it stops the application at startup with
  `SX-CORE-1004`, naming the bean.

`StratumPropertiesCustomizer` is in `stratum-core`, in the package
`com.exepex.stratum.core.properties`. Every starter brings it, and each module page names its own
customizer interface, or says that it is planned.

### Switches, shared properties and Spring Boot properties in Java

The module switches (`stratum.<module>.enabled`), the shared properties (`stratum.environment`,
`stratum.context-propagation.executor-beans`, `stratum.backward-compatible`) and any Spring Boot
property, such as `management.endpoints.web.exposure.include`, can be set in Java as default
properties of the application, in its `main` method.
They are read before any bean exists, so a customizer cannot set them:

```java
public static void main(String[] args) {
  var application = new SpringApplication(OrdersApplication.class);
  application.setDefaultProperties(
      Map.of(
          "stratum.cache.enabled", false,
          "stratum.environment", "prod",
          "management.endpoints.web.exposure.include", "health,info,prometheus"));
  application.run(args);
}
```

Default properties come last, so the same key in a file, an environment variable or a command-line
argument wins over them. Each module page lists the Spring Boot properties Stratum sets by default.
Stratum gives those only to keys you leave unset, so a value you set anywhere, default properties
included, wins over Stratum's. The one exception: the logging starter's format keys accept only
[Stratum's formats](../../starters/stratum-starter-logging/README.md#what-is-masked). Stratum has no setting of its
own for these keys, so default properties are the Java route for them.

## Level 2: adjust a bean with a customizer

This is a different kind of customizer from the `StratumPropertiesCustomizer` of level 1, which
changes a module's settings before any bean is built. A **customizer** at this level is a small bean
that receives a builder or a bean Stratum created and changes part of it. Stratum keeps building the
bean; your customizer runs on top. You keep every other default.

Add a header to every outgoing HTTP call:

```java
@Configuration
class HttpClientConfig {

  @Bean
  RestClientCustomizer clientNameHeader() {
    return builder -> builder.defaultHeader("X-Client-Name", "order-service");
  }
}
```

Customizers Stratum supports:

| Customizer | Adjusts | Module | Status |
| --- | --- | --- | --- |
| `RestClientCustomizer` (Spring Boot) | Every HTTP client built from Spring Boot's `RestClient.Builder` | http-client | Works today: Spring Boot applies it. On a Stratum client it runs first, and Stratum's pool replaces any request factory it sets ([HTTP client](../modules/http-client.md#customize)) |
| `StratumClientCustomizer` | One named client's builder, for what has no key ([ADR 0033](../adr/0033-http-client-starters-and-settings.md)); its keys go through `HttpClientPropertiesCustomizer` | http-client | Works today in the blocking starter |
| `StratumSecurityCustomizer` | The `HttpSecurity` before Stratum's chain is built | security | Planned |
| `StratumErrorResponseCustomizer` | Extra fields on every error response | web | Planned |
| `MeterFilter` / `ObservationFilter` (Micrometer) | Metric names, tags and observations | observability | Works today: Spring Boot applies them |
| `RedisCacheManagerBuilderCustomizer`, `CacheManagerCustomizer` (Spring Boot) | The Redis cache manager, and any cache manager, as Spring Boot builds them, after Stratum's customizer | cache | Works today, as does the module's level-1 settings customizer, `StratumCachePropertiesCustomizer` |
| `StratumKafkaErrorHandlerCustomizer` | Retry and dead-letter handling | kafka | Planned |

When several customizers of the same type exist, Spring applies them in `@Order` order.

## Level 3: replace a bean

Every bean Stratum creates is marked `@ConditionalOnMissingBean`. If your application defines a bean
of the same type, Stratum's version is not created and yours is used. The same holds for a bean from
your company's framework, except for the web starters' error beans: Stratum's are created too, and
the company's is the one injected, or, for a WebFlux error handler, the one ordered first answers; see
[Using Stratum with a company framework](../guides/company-framework.md#rule-2-the-companys-bean-wins).
The one exception is the routing data source, which stops startup instead
([ADR 0023](../adr/0023-stratum-next-to-a-company-framework.md)).

Example: a service with very specific security rules defines its own filter chain:

```java
@Configuration
class SecurityConfig {

  @Bean
  SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
    return http
        .authorizeHttpRequests(auth -> auth
            .requestMatchers("/internal/**").hasRole("OPS")
            .anyRequest().authenticated())
        .oauth2ResourceServer(oauth -> oauth.jwt(Customizer.withDefaults()))
        .build();
  }
}
```

> [!WARNING]
> When you replace a bean, **you** now own everything it did. In the example above you lose
> Stratum's public paths, CORS rules and error responses for `401` and `403`. Prefer a customizer
> (level 2) when you only need to add something.

Each module page lists the beans it creates under **What you get**, with their types, so you know
exactly what you would be replacing.

## Level 4: turn a module off

Every starter has a switch, and every module is **on when its starter is on the classpath**. Adding
a starter, or a [bundle](../modules/bundles.md), sets the module up without another line. Turn off
a module your service does not want Stratum to set up:

```yaml
stratum:
  cache:
    enabled: false
```

```properties
stratum.cache.enabled=false
```

Setting the property to `false` removes all of Stratum's beans and defaults for the module. Leaving
it unset, or empty, keeps the module on. With the module off, Spring Boot's own setup for the
libraries the starter brings still applies, such as Spring Security's default login; to avoid that,
leave the starter out. Switching a module off is useful for a test profile, or while you migrate one
concern at a time. If you never want the module, remove the starter from your `pom.xml`, or exclude
it from the bundle, instead.

The switch is read from properties only, not from a `StratumPropertiesCustomizer`: Spring decides
which beans to create before any customizer runs. To set it in Java, use the application's
[default properties](#switches-shared-properties-and-spring-boot-properties-in-java).

A module's own switches, such as `stratum.web.request-log.enabled`, apply only while the module is
on. Their defaults, often `true`, mean that a module comes with all its parts.

Some modules also let you switch off one part:

| Property | Turns off |
| --- | --- |
| `stratum.web.request-log.enabled=false` | Only the per-request log line |
| `management.tracing.export.enabled=false` | Only sending traces, with Spring Boot's own switch; metrics and health stay |

## Advanced: exclude one auto-configuration class

If you must, you can exclude a single Stratum auto-configuration class, as with any Spring Boot
auto-configuration. For example, to leave out, on Spring MVC, the request fields in logs, the
correlation ID, the request log line and the time limit:

```yaml
spring:
  autoconfigure:
    exclude:
      - com.exepex.stratum.webmvc.autoconfigure.WebMvcRequestFieldsAutoConfiguration
```

```properties
spring.autoconfigure.exclude=com.exepex.stratum.webmvc.autoconfigure.WebMvcRequestFieldsAutoConfiguration
```

Auto-configuration classes are marked `@StratumInternal`: their names may change in any release
([Public API](../guides/upgrading.md#public-api)). Prefer the `enabled` switches, which are part of
Stratum's public contract.

## Tell us when you override

If you find yourself overriding the same default in several services, the default is probably
wrong. Open an issue so it can be fixed once in Stratum, which is the whole point of having it.
