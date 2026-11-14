package com.instaklon.outbox;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurationPackages;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.context.PropertyPlaceholderAutoConfiguration;
import org.springframework.boot.context.annotation.ImportCandidates;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.boot.micrometer.metrics.autoconfigure.MeterRegistryCustomizer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The wiring a consuming service relies on, checked without a database or Kafka. */
class OutboxAutoConfigurationTest {

	private final ApplicationContextRunner runner = new ApplicationContextRunner()
			.withConfiguration(AutoConfigurations.of(PropertyPlaceholderAutoConfiguration.class, OutboxAutoConfiguration.class))
			// SpringApplication does this for a real application; a bare test context does not.
			.withInitializer(context -> context.getBeanFactory().setConversionService(ApplicationConversionService.getSharedInstance()))
			.withBean(OutboxRepository.class, () -> mock(OutboxRepository.class))
			.withBean(KafkaTemplate.class, () -> mock(KafkaTemplate.class))
			.withBean(PlatformTransactionManager.class, () -> {
				PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
				when(transactions.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
				return transactions;
			});

	@Test
	void isRegisteredForAutoConfiguration() {
		List<String> registered = new ArrayList<>();
		ImportCandidates.load(AutoConfiguration.class, getClass().getClassLoader()).forEach(registered::add);
		assertThat(registered).contains(OutboxAutoConfiguration.class.getName());
	}

	@Test
	void providesThePublisherAndExactlyOneRelay() {
		runner.run(context -> {
			assertThat(context).hasSingleBean(OutboxPublisher.class);
			assertThat(context).hasSingleBean(OutboxRelay.class);
			assertThat(context.getBean(OutboxRelay.class).isRunning()).isTrue();
		});
	}

	@Test
	void backsOffWhenTheApplicationDefinesItsOwnBeans() {
		OutboxPublisher own = new OutboxPublisher(mock(OutboxRepository.class));
		runner.withBean("ownPublisher", OutboxPublisher.class, () -> own).run(context -> {
			assertThat(context).hasSingleBean(OutboxPublisher.class);
			assertThat(context.getBean(OutboxPublisher.class)).isSameAs(own);
		});
	}

	@Test
	void addsItsPackageToTheAutoConfigurationPackages() {
		// This is what lets entity and repository scanning find OutboxEvent in an application with another base package.
		runner.run(context -> assertThat(AutoConfigurationPackages.get(context.getBeanFactory()))
				.contains("com.instaklon.outbox"));
	}

	@Test
	void doesNotRegisterItsPackageTwiceWhenTheApplicationPackageAlreadyCoversIt() {
		// The monolith's base package is com.instaklon; adding com.instaklon.outbox as well would make Spring Data
		// scan OutboxRepository twice.
		runner.withInitializer(context -> AutoConfigurationPackages.register((BeanDefinitionRegistry) context.getBeanFactory(), "com.instaklon"))
				.run(context -> assertThat(AutoConfigurationPackages.get(context.getBeanFactory()))
						.containsExactly("com.instaklon"));
	}

	@Test
	void registersTheOutboxGauges() {
		runner.run(context -> {
			@SuppressWarnings("unchecked")
			MeterRegistryCustomizer<MeterRegistry> customizer = context.getBean("outboxMetrics", MeterRegistryCustomizer.class);
			MeterRegistry registry = new SimpleMeterRegistry();
			customizer.customize(registry);
			assertThat(registry.find("instaklon.outbox.unsent.events").gauge()).isNotNull();
			assertThat(registry.find("instaklon.outbox.oldest.unsent.age").gauge()).isNotNull();
		});
	}

}
