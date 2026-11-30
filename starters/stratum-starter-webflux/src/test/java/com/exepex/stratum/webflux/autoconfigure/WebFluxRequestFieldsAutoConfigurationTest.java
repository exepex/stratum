package com.exepex.stratum.webflux.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;

import com.exepex.stratum.core.error.StratumException;
import com.exepex.stratum.web.CorrelationIdChooser;
import com.exepex.stratum.web.RequestBodyLimits;
import com.exepex.stratum.web.RequestFieldsPropagation;
import com.exepex.stratum.web.RequestFieldsReader;
import com.exepex.stratum.web.RequestLogWriter;
import com.exepex.stratum.web.ResponseTimeouts;
import com.exepex.stratum.web.StandardModeReport;
import com.exepex.stratum.web.WebConstants;
import com.exepex.stratum.web.WebProperties;
import com.exepex.stratum.webflux.CorrelationIdBaggageDecorator;
import com.exepex.stratum.webflux.CorrelationIdWebFilter;
import com.exepex.stratum.webflux.HandlerStartAdapter;
import com.exepex.stratum.webflux.RequestBodyLimitWebFilter;
import com.exepex.stratum.webflux.RequestFieldsWebFilter;
import com.exepex.stratum.webflux.RequestLogWebFilter;
import com.exepex.stratum.webflux.RequestRouteListener;
import com.exepex.stratum.webflux.ResponseTimeoutWebFilter;
import io.micrometer.tracing.Tracer;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.FieldSource;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.assertj.ApplicationContextAssertProvider;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.ReactiveWebApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.util.unit.DataSize;

@DisplayName(
    "WebFluxRequestFieldsAutoConfiguration creates the request fields and correlation beans")
class WebFluxRequestFieldsAutoConfigurationTest {

  /** A trusted proxy range whose prefix is longer than its address. */
  private static final String TOO_LONG_RANGE = "10.0.0.0/33";

  /** A reactive application with Stratum's request fields. */
  private final ReactiveWebApplicationContextRunner contextRunner =
      new ReactiveWebApplicationContextRunner()
          .withConfiguration(AutoConfigurations.of(WebFluxRequestFieldsAutoConfiguration.class));

  @Nested
  @DisplayName("when the module is switched on or off")
  class ModuleSwitch {

    @Test
    @DisplayName("with the module on, every request fields and correlation bean is created")
    void createsBeans() {
      contextRunner.run(
          context ->
              assertThat(context)
                  .hasSingleBean(RequestFieldsReader.class)
                  .hasSingleBean(CorrelationIdChooser.class)
                  .hasSingleBean(RequestFieldsPropagation.class)
                  .hasSingleBean(RequestFieldsWebFilter.class)
                  .hasSingleBean(HandlerStartAdapter.class)
                  .hasSingleBean(RequestRouteListener.class)
                  .hasSingleBean(ResponseTimeoutWebFilter.class)
                  .hasSingleBean(ResponseTimeouts.class)
                  .hasSingleBean(RequestBodyLimitWebFilter.class)
                  .hasSingleBean(RequestBodyLimits.class)
                  .hasSingleBean(CorrelationIdWebFilter.class)
                  .hasSingleBean(CorrelationIdBaggageDecorator.class)
                  .hasSingleBean(RequestLogWriter.class)
                  .hasSingleBean(StandardModeReport.class)
                  .hasSingleBean(RequestLogWebFilter.class));
    }

    @Test
    @DisplayName("with the module off, nothing is created")
    void moduleOffCreatesNothing() {
      contextRunner
          .withPropertyValues(WebConstants.ENABLED + "=false")
          .run(
              context ->
                  assertThat(context)
                      .doesNotHaveBean(RequestFieldsReader.class)
                      .doesNotHaveBean(RequestFieldsWebFilter.class)
                      .doesNotHaveBean(CorrelationIdWebFilter.class));
    }

    @Test
    @DisplayName("an application that is not a reactive web application gets nothing")
    void nonReactiveApplicationGetsNothing() {
      new ApplicationContextRunner()
          .withConfiguration(AutoConfigurations.of(WebFluxRequestFieldsAutoConfiguration.class))
          .run(context -> assertThat(context).doesNotHaveBean(RequestFieldsReader.class));
    }

    @Test
    @DisplayName(
        "without Micrometer Tracing, the fields are logged but no correlation ID is chosen")
    void withoutTracingNoCorrelationFilter() {
      contextRunner
          .withClassLoader(new FilteredClassLoader(Tracer.class))
          .run(
              context ->
                  assertThat(context)
                      .hasSingleBean(RequestFieldsWebFilter.class)
                      .doesNotHaveBean(CorrelationIdChooser.class)
                      .doesNotHaveBean(CorrelationIdWebFilter.class)
                      .doesNotHaveBean(CorrelationIdBaggageDecorator.class));
    }

    @Test
    @DisplayName("a trusted proxy range that does not fit its address stops startup")
    void badTrustedProxyStopsStartup() {
      contextRunner
          .withPropertyValues(WebConstants.CLIENT_IP_TRUSTED_PROXIES + "=" + TOO_LONG_RANGE)
          .run(
              context ->
                  assertThat(context)
                      .getFailure()
                      .rootCause()
                      .isInstanceOf(StratumException.class)
                      .hasMessageStartingWith("SX-CORE-1003")
                      .hasMessageNotContaining(TOO_LONG_RANGE));
    }

    @Test
    @DisplayName("a route that is not a valid path pattern stops startup with its key")
    void badRoutePatternStopsStartup() {
      contextRunner
          .withPropertyValues(WebConstants.TIMEOUT_ROUTES + "[/api/{id]=5s")
          .run(
              context ->
                  assertThat(context)
                      .getFailure()
                      .hasMessageContaining("SX-WEB-1009: ")
                      .hasMessageContaining(WebConstants.TIMEOUT_ROUTES + " has '/api/{id'"));
    }
  }

  @Nested
  @DisplayName("the limits a request gets when no limit is set for it")
  class RequestLimits {

    /**
     * The settings, and the time and body size limits of a request whose path no limit is set for:
     * the standard limits with stratum.backward-compatible unset, none with it true.
     */
    private static final List<Arguments> MODES_AND_LIMITS =
        List.of(
            Arguments.of(List.of(), List.of(Duration.ofSeconds(10), DataSize.ofKilobytes(256))),
            Arguments.of(
                List.of("stratum.backward-compatible=true"),
                List.of(Duration.ZERO, DataSize.ofBytes(0))));

    @ParameterizedTest(name = "{0} gives {1}")
    @FieldSource("MODES_AND_LIMITS")
    @DisplayName("are 10s and 256KB, or none with stratum.backward-compatible=true")
    void limitsFollowTheMode(List<String> settings, List<Object> limits) {
      contextRunner
          .withPropertyValues(settings.toArray(String[]::new))
          .run(
              context ->
                  assertThat(
                          List.of(
                              context.getBean(ResponseTimeouts.class).start("/", () -> {}).limit(),
                              context.getBean(RequestBodyLimits.class).start("/").limit()))
                      .isEqualTo(limits));
    }
  }

  @Nested
  @DisplayName("when the service or a company framework has its own beans")
  class BackingOff {

    @Test
    @DisplayName("the service's own reader replaces Stratum's")
    void serviceBeanWins() throws IOException {
      try (var serviceReader = defaultReader()) {
        contextRunner
            .withBean(RequestFieldsReader.class, () -> serviceReader)
            .run(
                context ->
                    assertThat(context)
                        .hasSingleBean(RequestFieldsReader.class)
                        .getBean(RequestFieldsReader.class)
                        .isSameAs(serviceReader));
      }
    }

    @Test
    @DisplayName("the service's own request log writer and filter replace Stratum's")
    void serviceRequestLogBeansWin() throws IOException {
      try (var reader = defaultReader()) {
        var serviceWriter =
            new RequestLogWriter(WebProperties.resolve(new MockEnvironment()), reader);
        var serviceFilter = new RequestLogWebFilter(serviceWriter);
        contextRunner
            .withBean(RequestLogWriter.class, () -> serviceWriter)
            .withBean(RequestLogWebFilter.class, () -> serviceFilter)
            .run(
                context ->
                    assertUsesServiceBeans(
                        context,
                        RequestLogWriter.class,
                        serviceWriter,
                        RequestLogWebFilter.class,
                        serviceFilter));
      }
    }

    @Test
    @DisplayName("the service's own body limits and body limit filter replace Stratum's")
    void serviceBodyLimitBeansWin() {
      var serviceLimits =
          new RequestBodyLimits(WebProperties.resolve(new MockEnvironment()), false);
      var serviceFilter = new RequestBodyLimitWebFilter(serviceLimits);
      contextRunner
          .withBean(RequestBodyLimits.class, () -> serviceLimits)
          .withBean(RequestBodyLimitWebFilter.class, () -> serviceFilter)
          .run(
              context ->
                  assertUsesServiceBeans(
                      context,
                      RequestBodyLimits.class,
                      serviceLimits,
                      RequestBodyLimitWebFilter.class,
                      serviceFilter));
    }

    @Test
    @DisplayName("the service's own timeouts and timeout filter replace Stratum's")
    void serviceTimeoutBeansWin() {
      try (var serviceTimeouts =
          new ResponseTimeouts(WebProperties.resolve(new MockEnvironment()), false)) {
        var serviceFilter = new ResponseTimeoutWebFilter(serviceTimeouts);
        contextRunner
            .withBean(ResponseTimeouts.class, () -> serviceTimeouts)
            .withBean(ResponseTimeoutWebFilter.class, () -> serviceFilter)
            .run(
                context ->
                    assertUsesServiceBeans(
                        context,
                        ResponseTimeouts.class,
                        serviceTimeouts,
                        ResponseTimeoutWebFilter.class,
                        serviceFilter));
      }
    }

    @Test
    @DisplayName("a company framework's auto-configuration with no order wins over Stratum's")
    void companyBeanWins() {
      contextRunner
          .withConfiguration(AutoConfigurations.of(CompanyBeansAutoConfiguration.class))
          .run(
              context ->
                  assertThat(context)
                      .hasSingleBean(RequestFieldsReader.class)
                      .getBean(RequestFieldsReader.class)
                      .isSameAs(CompanyBeansAutoConfiguration.READER));
    }
  }

  /** Checks that each of the service's two beans is the only one of its type. */
  private <A, B> void assertUsesServiceBeans(
      ApplicationContextAssertProvider<?, ?> context,
      Class<A> firstType,
      A firstBean,
      Class<B> secondType,
      B secondBean) {
    assertThat(context).hasSingleBean(firstType).getBean(firstType).isSameAs(firstBean);
    assertThat(context).hasSingleBean(secondType).getBean(secondType).isSameAs(secondBean);
  }

  /** Returns a reader with the default settings. */
  private static RequestFieldsReader defaultReader() {
    return RequestFieldsReader.from(WebProperties.resolve(new MockEnvironment()));
  }

  /** A company framework's auto-configuration that declares no order. */
  @AutoConfiguration
  static class CompanyBeansAutoConfiguration {

    /** The company's reader. */
    static final RequestFieldsReader READER = defaultReader();

    /**
     * Returns the company's reader.
     *
     * @return the reader
     */
    @Bean
    RequestFieldsReader companyRequestFieldsReader() {
      return READER;
    }
  }
}
