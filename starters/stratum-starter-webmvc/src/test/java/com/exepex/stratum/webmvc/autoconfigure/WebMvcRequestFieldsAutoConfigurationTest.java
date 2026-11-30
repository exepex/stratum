package com.exepex.stratum.webmvc.autoconfigure;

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
import com.exepex.stratum.webmvc.RequestBodyLimitFilter;
import com.exepex.stratum.webmvc.RequestBodyLimitInterceptor;
import com.exepex.stratum.webmvc.RequestLogFilter;
import com.exepex.stratum.webmvc.RequestRouteInterceptor;
import com.exepex.stratum.webmvc.ResponseTimeoutFilter;
import com.exepex.stratum.webmvc.ResponseTimeoutInterceptor;
import com.exepex.stratum.webmvc.testsupport.WebMvcRequestFieldsRunners;
import io.micrometer.observation.ObservationRegistry;
import io.micrometer.tracing.Tracer;
import java.io.IOException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.assertj.ApplicationContextAssertProvider;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.mock.env.MockEnvironment;

@DisplayName(
    "WebMvcRequestFieldsAutoConfiguration creates the request fields and correlation beans")
class WebMvcRequestFieldsAutoConfigurationTest {

  /** The name of the request fields filter's registration. */
  private static final String FIELDS_FILTER = "stratumRequestFieldsFilter";

  /** The name of the correlation ID filter's registration. */
  private static final String CORRELATION_FILTER = "stratumCorrelationIdFilter";

  /** The name of the filter that writes a caller's correlation ID into the baggage. */
  private static final String BAGGAGE_FILTER = "stratumCorrelationIdBaggageFilter";

  /** The name of the request log filter's registration. */
  private static final String REQUEST_LOG_FILTER = "stratumRequestLogFilter";

  /** The name of the timeout filter's registration. */
  private static final String TIMEOUT_FILTER = "stratumResponseTimeoutFilter";

  /** The name of the body limit filter's registration. */
  private static final String BODY_LIMIT_FILTER = "stratumRequestBodyLimitFilter";

  /** The name of the registration of the filter that cleans the logging context. */
  static final String MDC_CLEANUP_FILTER = "stratumMdcCleanupFilter";

  /** The name of the registration of the listener that cleans it after a failed request. */
  static final String MDC_CLEANUP_LISTENER = "stratumMdcCleanupListener";

  /** No observation registry: these tests record no failure. */
  private static final ObjectProvider<ObservationRegistry> NO_REGISTRY =
      new StaticListableBeanFactory().getBeanProvider(ObservationRegistry.class);

  /** A trusted proxy range whose prefix is longer than its address. */
  private static final String TOO_LONG_RANGE = "10.0.0.0/33";

  /** A servlet application with Stratum's request fields. */
  private final WebApplicationContextRunner contextRunner =
      WebMvcRequestFieldsRunners.requestFieldsRunner();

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
                  .hasSingleBean(RequestRouteInterceptor.class)
                  .hasSingleBean(ResponseTimeouts.class)
                  .hasSingleBean(ResponseTimeoutInterceptor.class)
                  .hasBean(TIMEOUT_FILTER)
                  .hasSingleBean(RequestBodyLimits.class)
                  .hasSingleBean(RequestBodyLimitInterceptor.class)
                  .hasBean(BODY_LIMIT_FILTER)
                  .hasBean(FIELDS_FILTER)
                  .hasBean(CORRELATION_FILTER)
                  .hasBean(BAGGAGE_FILTER)
                  .hasSingleBean(RequestLogWriter.class)
                  .hasSingleBean(StandardModeReport.class)
                  .hasBean(REQUEST_LOG_FILTER)
                  .hasBean(MDC_CLEANUP_FILTER)
                  .hasBean(MDC_CLEANUP_LISTENER));
    }

    @Test
    @DisplayName("with the module off, nothing is created")
    void moduleOffCreatesNothing() {
      contextRunner
          .withPropertyValues(WebConstants.ENABLED + "=false")
          .run(context -> assertNothingCreated(context));
    }

    @Test
    @DisplayName("an application that is not a servlet web application gets nothing")
    void nonServletApplicationGetsNothing() {
      new ApplicationContextRunner()
          .withConfiguration(AutoConfigurations.of(WebMvcRequestFieldsAutoConfiguration.class))
          .run(context -> assertNothingCreated(context));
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
                      .hasBean(FIELDS_FILTER)
                      .doesNotHaveBean(CorrelationIdChooser.class)
                      .doesNotHaveBean(CORRELATION_FILTER)
                      .doesNotHaveBean(BAGGAGE_FILTER));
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
        var serviceFilter = new FilterRegistrationBean<>(new RequestLogFilter(serviceWriter));
        contextRunner
            .withBean(RequestLogWriter.class, () -> serviceWriter)
            .withBean(REQUEST_LOG_FILTER, FilterRegistrationBean.class, () -> serviceFilter)
            .run(
                context ->
                    assertUsesServiceBeans(
                        context,
                        RequestLogWriter.class,
                        serviceWriter,
                        REQUEST_LOG_FILTER,
                        serviceFilter));
      }
    }

    @Test
    @DisplayName("the service's own body limits and body limit filter replace Stratum's")
    void serviceBodyLimitBeansWin() {
      var serviceLimits =
          new RequestBodyLimits(WebProperties.resolve(new MockEnvironment()), false);
      var serviceFilter =
          new FilterRegistrationBean<>(new RequestBodyLimitFilter(serviceLimits, NO_REGISTRY));
      contextRunner
          .withBean(RequestBodyLimits.class, () -> serviceLimits)
          .withBean(BODY_LIMIT_FILTER, FilterRegistrationBean.class, () -> serviceFilter)
          .run(
              context ->
                  assertUsesServiceBeans(
                      context,
                      RequestBodyLimits.class,
                      serviceLimits,
                      BODY_LIMIT_FILTER,
                      serviceFilter));
    }

    @Test
    @DisplayName("the service's own timeouts and timeout filter replace Stratum's")
    void serviceTimeoutBeansWin() {
      try (var serviceTimeouts =
          new ResponseTimeouts(WebProperties.resolve(new MockEnvironment()), false)) {
        var serviceFilter =
            new FilterRegistrationBean<>(new ResponseTimeoutFilter(serviceTimeouts, NO_REGISTRY));
        contextRunner
            .withBean(ResponseTimeouts.class, () -> serviceTimeouts)
            .withBean(TIMEOUT_FILTER, FilterRegistrationBean.class, () -> serviceFilter)
            .run(
                context ->
                    assertUsesServiceBeans(
                        context,
                        ResponseTimeouts.class,
                        serviceTimeouts,
                        TIMEOUT_FILTER,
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

  /** Checks that none of the module's beans exists. */
  private void assertNothingCreated(ApplicationContextAssertProvider<?, ?> context) {
    assertThat(context)
        .doesNotHaveBean(RequestFieldsReader.class)
        .doesNotHaveBean(FIELDS_FILTER)
        .doesNotHaveBean(CORRELATION_FILTER)
        .doesNotHaveBean(MDC_CLEANUP_FILTER)
        .doesNotHaveBean(MDC_CLEANUP_LISTENER);
  }

  /**
   * Checks that the service's bean is the only one of its type, and that its filter registration
   * took the name of Stratum's.
   */
  private <T> void assertUsesServiceBeans(
      ApplicationContextAssertProvider<?, ?> context,
      Class<T> type,
      T serviceBean,
      String filterName,
      FilterRegistrationBean<?> serviceFilter) {
    assertThat(context).hasSingleBean(type).getBean(type).isSameAs(serviceBean);
    assertThat(context).getBean(filterName).isSameAs(serviceFilter);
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
