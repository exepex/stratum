package com.exepex.stratum.webflux.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;

import com.exepex.stratum.core.error.CoreErrorCode;
import com.exepex.stratum.core.error.StratumException;
import com.exepex.stratum.web.BackwardCompatibleModeReport;
import com.exepex.stratum.web.BootErrorBodyCounter;
import com.exepex.stratum.web.ErrorResponseFactory;
import com.exepex.stratum.web.WebConstants;
import com.exepex.stratum.web.WebErrorCode;
import com.exepex.stratum.web.WebProperties;
import com.exepex.stratum.web.WebPropertiesCustomizer;
import com.exepex.stratum.webflux.ProblemDetailIdsInterceptor;
import com.exepex.stratum.webflux.StratumErrorAttributes;
import com.exepex.stratum.webflux.StratumErrorWebExceptionHandler;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.assertj.AssertableReactiveWebApplicationContext;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.ReactiveWebApplicationContextRunner;
import org.springframework.boot.webflux.autoconfigure.WebFluxAutoConfiguration;
import org.springframework.boot.webflux.autoconfigure.error.ErrorWebFluxAutoConfiguration;
import org.springframework.boot.webflux.error.DefaultErrorAttributes;
import org.springframework.boot.webflux.error.ErrorAttributes;
import org.springframework.boot.webflux.error.ErrorWebExceptionHandler;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.http.server.reactive.MockServerHttpResponse;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.adapter.WebHttpHandlerBuilder;
import reactor.core.publisher.Mono;

@DisplayName("WebFluxErrorResponsesAutoConfiguration creates the WebFlux error handling beans")
class WebFluxErrorResponsesAutoConfigurationTest {

  /** A reactive application with Stratum's and Spring Boot's error handling. */
  private final ReactiveWebApplicationContextRunner contextRunner =
      new ReactiveWebApplicationContextRunner()
          .withConfiguration(
              AutoConfigurations.of(
                  WebFluxErrorResponsesAutoConfiguration.class,
                  WebFluxAutoConfiguration.class,
                  ErrorWebFluxAutoConfiguration.class));

  @Nested
  @DisplayName("when the module is switched on or off")
  class ModuleSwitch {

    @Test
    @DisplayName("with the module on, Stratum's error beans replace Spring Boot's")
    void createsBeans() {
      contextRunner.run(
          context -> {
            assertThat(context)
                .hasSingleBean(WebProperties.class)
                .hasSingleBean(ErrorResponseFactory.class)
                .hasSingleBean(BackwardCompatibleModeReport.class)
                .hasSingleBean(BootErrorBodyCounter.class)
                .hasSingleBean(ProblemDetailIdsInterceptor.class)
                .hasSingleBean(ErrorWebExceptionHandler.class);
            assertThat(context.getBean(ErrorAttributes.class))
                .isInstanceOf(StratumErrorAttributes.class);
            assertThat(context.getBean(ErrorWebExceptionHandler.class))
                .isInstanceOf(StratumErrorWebExceptionHandler.class);
          });
    }

    @Test
    @DisplayName("with the module off, Spring Boot's error handling is left as it is")
    void moduleOffCreatesNothing() {
      contextRunner
          .withPropertyValues(WebConstants.ENABLED + "=false")
          .run(context -> assertBootErrorHandlingOnly(context));
    }

    /** Checks that the context has Spring Boot's error beans and none of Stratum's. */
    private void assertBootErrorHandlingOnly(AssertableReactiveWebApplicationContext context) {
      assertThat(context)
          .doesNotHaveBean(ErrorResponseFactory.class)
          .doesNotHaveBean(ProblemDetailIdsInterceptor.class);
      assertThat(context.getBean(ErrorAttributes.class))
          .isNotInstanceOf(StratumErrorAttributes.class);
      assertThat(context.getBean(ErrorWebExceptionHandler.class))
          .isNotInstanceOf(StratumErrorWebExceptionHandler.class);
    }

    @Test
    @DisplayName("an application that is not a reactive web application gets nothing")
    void nonReactiveApplicationGetsNothing() {
      new ApplicationContextRunner()
          .withConfiguration(AutoConfigurations.of(WebFluxErrorResponsesAutoConfiguration.class))
          .run(context -> assertThat(context).doesNotHaveBean(ErrorResponseFactory.class));
    }

    @Test
    @DisplayName("without Micrometer, there is no counter and the error beans still start")
    void withoutMicrometerHasNoCounter() {
      contextRunner
          .withClassLoader(new FilteredClassLoader(MeterRegistry.class))
          .run(
              context ->
                  assertThat(context)
                      .hasNotFailed()
                      .doesNotHaveBean(BootErrorBodyCounter.class)
                      .hasSingleBean(StratumErrorWebExceptionHandler.class));
    }
  }

  @Nested
  @DisplayName("when the service or a company framework has its own beans")
  class BackingOff {

    @Test
    @DisplayName("the service's own beans replace Stratum's")
    void serviceBeansWin() {
      var serviceFactory = factoryWithNoStatuses();
      var serviceErrorAttributes = new DefaultErrorAttributes();
      ErrorWebExceptionHandler serviceHandler = (exchange, failure) -> null;
      contextRunner
          .withBean(ErrorResponseFactory.class, () -> serviceFactory)
          .withBean(ErrorAttributes.class, () -> serviceErrorAttributes)
          .withBean(ErrorWebExceptionHandler.class, () -> serviceHandler)
          .run(
              context -> {
                assertThat(context)
                    .hasSingleBean(ErrorResponseFactory.class)
                    .getBean(ErrorResponseFactory.class)
                    .isSameAs(serviceFactory);
                assertThat(context)
                    .hasSingleBean(ErrorAttributes.class)
                    .getBean(ErrorAttributes.class)
                    .isSameAs(serviceErrorAttributes);
                assertThat(context)
                    .hasSingleBean(ErrorWebExceptionHandler.class)
                    .getBean(ErrorWebExceptionHandler.class)
                    .isSameAs(serviceHandler);
              });
    }

    @Test
    @DisplayName(
        "a company framework's auto-configuration with no order wins: its beans are the ones"
            + " injected, though Stratum's, ordered before Spring Boot's, are also created")
    void companyBeansAreInjected() {
      new ReactiveWebApplicationContextRunner()
          .withConfiguration(
              AutoConfigurations.of(
                  WebFluxErrorResponsesAutoConfiguration.class,
                  WebFluxAutoConfiguration.class,
                  ErrorWebFluxAutoConfiguration.class,
                  CompanyBeansAutoConfiguration.class))
          .run(
              context -> {
                assertThat(context.getBean(ErrorResponseFactory.class))
                    .isSameAs(CompanyBeansAutoConfiguration.FACTORY);
                assertThat(context.getBean(ErrorAttributes.class))
                    .isSameAs(CompanyBeansAutoConfiguration.ERROR_ATTRIBUTES);
              });
    }

    @Test
    @DisplayName(
        "a company framework's error handler with no order earlier than Stratum's does not answer:"
            + " WebFlux runs every handler in order, and Stratum's, at -1, answers first")
    void stratumHandlerAnswersBeforeCompanyHandler() {
      companyRunner(CompanyHandlerAutoConfiguration.class)
          .run(
              context ->
                  assertThat(answerToMissingPath(context))
                      .returns(HttpStatus.NOT_FOUND, MockServerHttpResponse::getStatusCode)
                      .extracting(response -> response.getBodyAsString().block())
                      .asString()
                      .contains(WebErrorCode.NOT_FOUND.getCode()));
    }

    @Test
    @DisplayName(
        "a company framework's error handler ordered before -1 answers instead of Stratum's")
    void earlierCompanyHandlerAnswers() {
      companyRunner(EarlierCompanyHandlerAutoConfiguration.class)
          .run(
              context ->
                  assertThat(answerToMissingPath(context).getStatusCode())
                      .isEqualTo(HttpStatus.I_AM_A_TEAPOT));
    }

    /** Returns a reactive application with the given company auto-configuration after Stratum's. */
    private ReactiveWebApplicationContextRunner companyRunner(Class<?> companyConfiguration) {
      return contextRunner.withConfiguration(AutoConfigurations.of(companyConfiguration));
    }

    /** Sends a request to a path no handler serves and returns the response it got. */
    private MockServerHttpResponse answerToMissingPath(ApplicationContext context) {
      var exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/missing"));
      WebHttpHandlerBuilder.applicationContext(context)
          .build()
          .handle(exchange.getRequest(), exchange.getResponse())
          .block();
      return exchange.getResponse();
    }
  }

  @Nested
  @DisplayName("when the service declares a web customizer as a bean")
  class CustomizerBean {

    @Test
    @DisplayName("a web customizer declared as a bean stops startup with SX-CORE-1004")
    void customizerBeanStopsStartup() {
      contextRunner
          .withBean("webCustomizer", WebPropertiesCustomizer.class, () -> settings -> settings)
          .run(
              context ->
                  assertThat(context)
                      .getFailure()
                      .rootCause()
                      .isInstanceOf(StratumException.class)
                      .hasMessage(
                          "SX-CORE-1004: "
                              + CoreErrorCode.CUSTOMIZER_DECLARED_AS_BEAN.getDescription()
                              + ": customizer beans webCustomizer (WebPropertiesCustomizer)"));
    }
  }

  /** Returns a factory with no error statuses. */
  private static ErrorResponseFactory factoryWithNoStatuses() {
    return new ErrorResponseFactory(
        WebProperties.builder()
            .error(WebProperties.ErrorSettings.builder().statuses(Map.of()).build())
            .build(),
        false);
  }

  /** A company framework's auto-configuration that declares no order. */
  @AutoConfiguration
  static class CompanyBeansAutoConfiguration {

    /** The company's factory. */
    static final ErrorResponseFactory FACTORY = factoryWithNoStatuses();

    /** The company's error attributes. */
    static final ErrorAttributes ERROR_ATTRIBUTES = new DefaultErrorAttributes();

    /**
     * Returns the company's factory.
     *
     * @return the factory
     */
    @Bean
    ErrorResponseFactory companyErrorResponseFactory() {
      return FACTORY;
    }

    /**
     * Returns the company's error attributes.
     *
     * @return the error attributes
     */
    @Bean
    ErrorAttributes companyErrorAttributes() {
      return ERROR_ATTRIBUTES;
    }
  }

  /** A company framework's auto-configuration whose error handler has no order. */
  @AutoConfiguration
  static class CompanyHandlerAutoConfiguration {

    /**
     * Returns the company's error handler.
     *
     * @return the handler, which answers 418
     */
    @Bean
    ErrorWebExceptionHandler companyErrorWebExceptionHandler() {
      return new TeapotErrorHandler();
    }
  }

  /** A company framework's auto-configuration whose error handler runs before Stratum's. */
  @AutoConfiguration
  static class EarlierCompanyHandlerAutoConfiguration {

    /**
     * Returns the company's error handler, ordered before Stratum's at -1.
     *
     * @return the handler, which answers 418
     */
    @Bean
    @Order(-2)
    ErrorWebExceptionHandler companyErrorWebExceptionHandler() {
      return new TeapotErrorHandler();
    }
  }

  /**
   * A company's error handler that answers every failure with 418, so the test sees who answered.
   */
  static class TeapotErrorHandler implements ErrorWebExceptionHandler {

    /**
     * Answers the failed request with 418.
     *
     * @param exchange the failed request and its response
     * @param failure what failed
     * @return when the response is complete
     */
    @Override
    public Mono<Void> handle(ServerWebExchange exchange, Throwable failure) {
      exchange.getResponse().setStatusCode(HttpStatus.I_AM_A_TEAPOT);
      return exchange.getResponse().setComplete();
    }
  }
}
