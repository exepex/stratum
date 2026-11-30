package com.exepex.stratum.webmvc.autoconfigure;

import static com.exepex.stratum.webmvc.autoconfigure.WebMvcRequestFieldsAutoConfigurationTest.MDC_CLEANUP_FILTER;
import static com.exepex.stratum.webmvc.autoconfigure.WebMvcRequestFieldsAutoConfigurationTest.MDC_CLEANUP_LISTENER;
import static org.assertj.core.api.Assertions.assertThat;

import com.exepex.stratum.webmvc.ServletRequestMdcCleanupFilter;
import com.exepex.stratum.webmvc.ServletRequestMdcCleanupListener;
import com.exepex.stratum.webmvc.testsupport.WebMvcRequestFieldsRunners;
import jakarta.servlet.DispatcherType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.assertj.ApplicationContextAssertProvider;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.boot.web.servlet.ServletListenerRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.core.Ordered;

@DisplayName(
    "WebMvcRequestFieldsAutoConfiguration cleans the logging context when each request ends")
class WebMvcLoggingContextCleanupTest {

  /** A servlet application with Stratum's request fields. */
  private final WebApplicationContextRunner contextRunner =
      WebMvcRequestFieldsRunners.requestFieldsRunner();

  @Test
  @DisplayName(
      "the cleanup filter runs first in the chain, on request, async and error dispatches, and"
          + " its listener is registered")
  void registersCleanupFirstOnEveryDispatch() {
    contextRunner.run(
        context -> {
          var registration = context.getBean(MDC_CLEANUP_FILTER, FilterRegistrationBean.class);
          assertThat(registration.getFilter()).isInstanceOf(ServletRequestMdcCleanupFilter.class);
          assertThat(registration.getOrder()).isEqualTo(Ordered.HIGHEST_PRECEDENCE);
          assertThat(registration.determineDispatcherTypes())
              .containsExactlyInAnyOrder(
                  DispatcherType.REQUEST, DispatcherType.ASYNC, DispatcherType.ERROR);
          assertThat(
                  context
                      .getBean(MDC_CLEANUP_LISTENER, ServletListenerRegistrationBean.class)
                      .getListener())
              .isInstanceOf(ServletRequestMdcCleanupListener.class);
        });
  }

  @Test
  @DisplayName("the service's own cleanup filter and listener, by name, replace Stratum's")
  void serviceCleanupBeansWin() {
    var serviceFilter = new FilterRegistrationBean<>(new ServletRequestMdcCleanupFilter());
    var serviceListener =
        new ServletListenerRegistrationBean<>(new ServletRequestMdcCleanupListener());
    contextRunner
        .withBean(MDC_CLEANUP_FILTER, FilterRegistrationBean.class, () -> serviceFilter)
        .withBean(
            MDC_CLEANUP_LISTENER, ServletListenerRegistrationBean.class, () -> serviceListener)
        .run(context -> assertUsesCleanupBeans(context, serviceFilter, serviceListener));
  }

  @Test
  @DisplayName("a company framework's cleanup beans, with no order, win over Stratum's")
  void companyCleanupBeansWin() {
    contextRunner
        .withConfiguration(AutoConfigurations.of(CompanyCleanupAutoConfiguration.class))
        .run(
            context ->
                assertUsesCleanupBeans(
                    context,
                    CompanyCleanupAutoConfiguration.CLEANUP_FILTER,
                    CompanyCleanupAutoConfiguration.CLEANUP_LISTENER));
  }

  /** Checks that the given filter and listener registrations took the names of Stratum's. */
  private void assertUsesCleanupBeans(
      ApplicationContextAssertProvider<?, ?> context, Object filter, Object listener) {
    assertThat(context).getBean(MDC_CLEANUP_FILTER).isSameAs(filter);
    assertThat(context).getBean(MDC_CLEANUP_LISTENER).isSameAs(listener);
  }

  /** A company framework's auto-configuration that declares no order. */
  @AutoConfiguration
  static class CompanyCleanupAutoConfiguration {

    /** The company's registration of the cleanup filter. */
    static final FilterRegistrationBean<ServletRequestMdcCleanupFilter> CLEANUP_FILTER =
        new FilterRegistrationBean<>(new ServletRequestMdcCleanupFilter());

    /** The company's registration of the cleanup listener. */
    static final ServletListenerRegistrationBean<ServletRequestMdcCleanupListener>
        CLEANUP_LISTENER =
            new ServletListenerRegistrationBean<>(new ServletRequestMdcCleanupListener());

    /**
     * Returns the company's registration of the cleanup filter.
     *
     * @return the registration
     */
    @Bean
    FilterRegistrationBean<ServletRequestMdcCleanupFilter> stratumMdcCleanupFilter() {
      return CLEANUP_FILTER;
    }

    /**
     * Returns the company's registration of the cleanup listener.
     *
     * @return the registration
     */
    @Bean
    ServletListenerRegistrationBean<ServletRequestMdcCleanupListener> stratumMdcCleanupListener() {
      return CLEANUP_LISTENER;
    }
  }
}
