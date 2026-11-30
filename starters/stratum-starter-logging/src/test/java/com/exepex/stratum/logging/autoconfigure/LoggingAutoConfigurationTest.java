package com.exepex.stratum.logging.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;

import com.exepex.stratum.core.error.CoreErrorCode;
import com.exepex.stratum.core.error.StratumException;
import com.exepex.stratum.core.logging.LogRedaction;
import com.exepex.stratum.core.properties.StratumPropertiesCustomizer;
import com.exepex.stratum.logging.LoggingConstants;
import com.exepex.stratum.logging.LoggingProperties;
import com.exepex.stratum.logging.workflow.ReactiveWorkflows;
import com.exepex.stratum.logging.workflow.WorkflowAspect;
import com.exepex.stratum.logging.workflow.Workflows;
import io.micrometer.context.ContextExecutorService;
import io.micrometer.observation.ObservationRegistry;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.aspectj.weaver.Advice;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import reactor.core.publisher.Hooks;
import reactor.core.publisher.Mono;

@DisplayName("LoggingAutoConfiguration creates the workflow beans")
class LoggingAutoConfigurationTest {

  private static final String REACTOR_CONTEXT_PROPAGATION = "spring.reactor.context-propagation";

  private final ApplicationContextRunner contextRunner =
      new ApplicationContextRunner()
          .withConfiguration(AutoConfigurations.of(LoggingAutoConfiguration.class));

  @Nested
  @DisplayName("the marker that the redaction runs")
  class RedactionMarker {

    @Test
    @DisplayName("with the module on, the marker exists")
    void markerWhileModuleOn() {
      contextRunner.run(context -> assertThat(context).hasSingleBean(LogRedaction.class));
    }

    @Test
    @DisplayName("with the module off, there is no marker, as the redaction does not run")
    void noMarkerWhileModuleOff() {
      contextRunner
          .withPropertyValues(LoggingConstants.ENABLED + "=false")
          .run(context -> assertThat(context).doesNotHaveBean(LogRedaction.class));
    }

    @Test
    @DisplayName("a marker the service declares replaces Stratum's")
    void serviceMarkerWins() {
      var serviceMarker = new LogRedaction();

      contextRunner
          .withBean(LogRedaction.class, () -> serviceMarker)
          .run(
              context ->
                  assertThat(context)
                      .hasSingleBean(LogRedaction.class)
                      .getBean(LogRedaction.class)
                      .isSameAs(serviceMarker));
    }
  }

  @Nested
  @DisplayName("with the module switched on or off")
  class ModuleSwitch {

    @Test
    @DisplayName("with the module on, the workflows, reactive workflows and aspect are created")
    void createsBeans() {
      contextRunner.run(
          context ->
              assertThat(context)
                  .hasSingleBean(Workflows.class)
                  .hasSingleBean(ReactiveWorkflows.class)
                  .hasSingleBean(WorkflowAspect.class));
    }

    @Test
    @DisplayName("with the module off, nothing is created")
    void moduleOffCreatesNothing() {
      contextRunner
          .withPropertyValues(LoggingConstants.ENABLED + "=false")
          .run(
              context ->
                  assertThat(context)
                      .doesNotHaveBean(Workflows.class)
                      .doesNotHaveBean(WorkflowAspect.class));
    }

    @Test
    @DisplayName("with an ObservationRegistry, each workflow is observed in it")
    void usesServiceRegistry() {
      var observationRegistry = ObservationRegistry.create();
      observationRegistry.observationConfig().observationHandler(context -> true);

      contextRunner
          .withBean(ObservationRegistry.class, () -> observationRegistry)
          .run(
              context ->
                  assertThat(
                          context
                              .getBean(Workflows.class)
                              .call(
                                  "ORDER_CHECKOUT",
                                  () -> currentObservationName(observationRegistry)))
                      .isEqualTo(LoggingConstants.WORKFLOW_OBSERVATION));
    }

    /** Returns the name of the observation running now in the registry. */
    private String currentObservationName(ObservationRegistry observationRegistry) {
      return Objects.requireNonNull(observationRegistry.getCurrentObservation())
          .getContext()
          .getName();
    }
  }

  @Nested
  @DisplayName("when the service or a company framework has its own beans")
  class BackingOff {

    @Test
    @DisplayName("the service's own beans replace Stratum's")
    void serviceBeansWin() {
      var serviceWorkflows = new Workflows(ObservationRegistry.NOOP);
      var serviceReactiveWorkflows = new ReactiveWorkflows(serviceWorkflows);
      var serviceAspect = new WorkflowAspect(serviceWorkflows, serviceReactiveWorkflows);
      contextRunner
          .withBean(Workflows.class, () -> serviceWorkflows)
          .withBean(ReactiveWorkflows.class, () -> serviceReactiveWorkflows)
          .withBean(WorkflowAspect.class, () -> serviceAspect)
          .run(
              context -> {
                assertThat(context)
                    .hasSingleBean(Workflows.class)
                    .getBean(Workflows.class)
                    .isSameAs(serviceWorkflows);
                assertThat(context)
                    .hasSingleBean(WorkflowAspect.class)
                    .getBean(WorkflowAspect.class)
                    .isSameAs(serviceAspect);
                assertThat(context)
                    .hasSingleBean(ReactiveWorkflows.class)
                    .getBean(ReactiveWorkflows.class)
                    .isSameAs(serviceReactiveWorkflows);
              });
    }

    @Test
    @DisplayName("a company framework's auto-configuration with no order wins over Stratum's")
    void companyBeansWin() {
      new ApplicationContextRunner()
          .withConfiguration(
              AutoConfigurations.of(
                  LoggingAutoConfiguration.class, CompanyBeansAutoConfiguration.class))
          .run(
              context -> {
                assertThat(context)
                    .hasSingleBean(Workflows.class)
                    .getBean(Workflows.class)
                    .isSameAs(CompanyBeansAutoConfiguration.WORKFLOWS);
                assertThat(context)
                    .hasSingleBean(WorkflowAspect.class)
                    .getBean(WorkflowAspect.class)
                    .isSameAs(CompanyBeansAutoConfiguration.ASPECT);
                assertThat(context)
                    .hasSingleBean(ReactiveWorkflows.class)
                    .getBean(ReactiveWorkflows.class)
                    .isSameAs(CompanyBeansAutoConfiguration.REACTIVE_WORKFLOWS);
              });
    }
  }

  @Nested
  @DisplayName("when an optional library is missing")
  class OptionalLibraries {

    @Test
    @DisplayName("without AspectJ, there is no aspect but the workflows still work")
    void withoutAspectjCreatesNoAspect() {
      contextRunner
          .withClassLoader(new FilteredClassLoader(Advice.class))
          .run(
              context ->
                  assertThat(context)
                      .hasSingleBean(Workflows.class)
                      .doesNotHaveBean(WorkflowAspect.class));
    }

    @Test
    @DisplayName("without Reactor, there are no reactive workflows but the aspect still works")
    void withoutReactorCreatesNoReactiveWorkflows() {
      contextRunner
          .withClassLoader(new FilteredClassLoader(Mono.class))
          .run(
              context ->
                  assertThat(context)
                      .doesNotHaveBean(ReactiveWorkflows.class)
                      .hasSingleBean(WorkflowAspect.class));
    }
  }

  @Nested
  @DisplayName("with a customizer declared as a bean")
  class JavaConfiguration {

    @Test
    @DisplayName("a logging customizer declared as a bean stops startup with SX-CORE-1004")
    void customizerBeanStopsStartup() {
      contextRunner
          .withUserConfiguration(CustomizerAsBeanConfiguration.class)
          .run(
              context ->
                  assertThat(context)
                      .getFailure()
                      .rootCause()
                      .isInstanceOf(StratumException.class)
                      .hasMessage(
                          "SX-CORE-1004: "
                              + CoreErrorCode.CUSTOMIZER_DECLARED_AS_BEAN.getDescription()
                              + ": customizer beans loggingCustomizer"
                              + " (StratumPropertiesCustomizer)"));
    }

    @Test
    @DisplayName("a customizer bean without its settings type also stops startup with SX-CORE-1004")
    void untypedCustomizerBeanStopsStartup() {
      contextRunner
          .withBean("untypedCustomizer", StratumPropertiesCustomizer.class, this::keepSettings)
          .run(
              context ->
                  assertThat(context)
                      .getFailure()
                      .rootCause()
                      .hasMessageEndingWith(
                          ": customizer beans untypedCustomizer (StratumPropertiesCustomizer)"));
    }

    /** Returns a customizer, without its settings type, that keeps the settings it receives. */
    private StratumPropertiesCustomizer keepSettings() {
      return settings -> settings;
    }
  }

  @Nested
  @DisplayName("when work moves to another thread")
  class ContextPropagation {

    @Test
    @DisplayName(
        "a service's ExecutorService bean is wrapped so its tasks keep the context, unless"
            + " stratum.context-propagation.executor-beans is false")
    void wrapsServiceExecutorServiceBeans() {
      contextRunner
          .withUserConfiguration(ServiceExecutorServiceBean.class)
          .run(
              context ->
                  assertThat(context.getBean(ExecutorService.class))
                      .isInstanceOf(ContextExecutorService.class));
      contextRunner
          .withPropertyValues("stratum.context-propagation.executor-beans=false")
          .withUserConfiguration(ServiceExecutorServiceBean.class)
          .run(
              context ->
                  assertThat(context.getBean(ExecutorService.class))
                      .isNotInstanceOf(ContextExecutorService.class));
    }

    @Test
    @DisplayName(
        "Reactor carries the context into every operator only when the setting it sees while beans"
            + " are created is auto, so a service's own limited wins")
    void reactorContextPropagationFollowsFinalSetting() {
      Hooks.disableAutomaticContextPropagation();
      contextRunner
          .withPropertyValues(REACTOR_CONTEXT_PROPAGATION + "=limited")
          .run(_ -> assertThat(Hooks.isAutomaticContextPropagationEnabled()).isFalse());
      contextRunner
          .withPropertyValues(REACTOR_CONTEXT_PROPAGATION + "=auto")
          .run(_ -> assertThat(Hooks.isAutomaticContextPropagationEnabled()).isTrue());
      Hooks.disableAutomaticContextPropagation();
    }
  }

  /** A company framework's auto-configuration that declares no order. */
  @AutoConfiguration
  static class CompanyBeansAutoConfiguration {

    /** The company's workflows. */
    static final Workflows WORKFLOWS = new Workflows(ObservationRegistry.NOOP);

    /** The company's reactive workflows. */
    static final ReactiveWorkflows REACTIVE_WORKFLOWS = new ReactiveWorkflows(WORKFLOWS);

    /** The company's aspect. */
    static final WorkflowAspect ASPECT = new WorkflowAspect(WORKFLOWS, REACTIVE_WORKFLOWS);

    /**
     * Returns the company's workflows.
     *
     * @return the workflows
     */
    @Bean
    Workflows companyWorkflows() {
      return WORKFLOWS;
    }

    /**
     * Returns the company's aspect.
     *
     * @return the aspect
     */
    @Bean
    WorkflowAspect companyWorkflowAspect() {
      return ASPECT;
    }

    /**
     * Returns the company's reactive workflows.
     *
     * @return the reactive workflows
     */
    @Bean
    ReactiveWorkflows companyReactiveWorkflows() {
      return REACTIVE_WORKFLOWS;
    }
  }

  /** A service that declares its logging customizer as a bean, which comes too late. */
  @Configuration(proxyBeanMethods = false)
  static class CustomizerAsBeanConfiguration {

    /**
     * Returns a customizer that would switch to GELF.
     *
     * @return the customizer
     */
    @Bean
    StratumPropertiesCustomizer<LoggingProperties> loggingCustomizer() {
      return properties -> properties.toBuilder().format(LoggingProperties.LogFormat.GELF).build();
    }
  }

  /** A pool the service declares as an {@code ExecutorService} bean. */
  @Configuration(proxyBeanMethods = false)
  static class ServiceExecutorServiceBean {

    /**
     * Returns the service's pool.
     *
     * @return the pool
     */
    @Bean
    ExecutorService invoiceRenderingPool() {
      return Executors.newSingleThreadExecutor();
    }
  }
}
