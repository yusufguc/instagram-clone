package com.instaklon.outbox;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.tracing.Tracer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurationPackages;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.micrometer.metrics.autoconfigure.MeterRegistryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.beans.factory.config.ConstructorArgumentValues;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.ImportBeanDefinitionRegistrar;
import org.springframework.context.annotation.Import;
import org.springframework.core.type.AnnotationMetadata;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * Wires the outbox into any Spring Boot application that has this jar, whatever its base package.
 *
 * {@link OutboxPackageRegistrar} adds this library's package to Boot's auto-configuration packages (what
 * {@code @AutoConfigurationPackage} does), which is where
 * entity scanning and JPA repository scanning look in addition to the application's own: {@link OutboxEvent} and
 * {@link OutboxRepository} are found without the application declaring {@code @EntityScan} or
 * {@code @EnableJpaRepositories} (which would replace its own scanning instead of extending it). The classes are
 * deliberately not {@code @Component}s: an application whose base package covers this one would otherwise register
 * them a second time, outside the conditions here.
 *
 * Every bean backs off when the application defines its own.
 */
// Before the JPA auto-configurations: they read the auto-configuration packages when they register repositories, so
// the package registered below must be there by then (an application whose own package does not cover this one,
// such as moderation-service, would otherwise not find OutboxRepository).
@AutoConfiguration(afterName = "org.springframework.boot.kafka.autoconfigure.KafkaAutoConfiguration", beforeName = {
		"org.springframework.boot.data.jpa.autoconfigure.DataJpaRepositoriesAutoConfiguration",
		"org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration"
})
@Import(OutboxAutoConfiguration.OutboxPackageRegistrar.class)
public class OutboxAutoConfiguration {

	@Bean
	@ConditionalOnMissingBean
	public OutboxPublisher outboxPublisher(OutboxRepository outboxRepository, ObjectProvider<OutboxTracing> tracing) {
		return new OutboxPublisher(outboxRepository, tracing.getIfAvailable(() -> OutboxTracing.NONE));
	}

	@Bean
	@ConditionalOnMissingBean
	public OutboxRelay outboxRelay(OutboxRepository outboxRepository, KafkaTemplate<String, Object> kafkaTemplate,
			PlatformTransactionManager transactionManager,
			@Value("${app.outbox.batch-size:100}") int batchSize,
			@Value("${app.outbox.send-timeout:PT10S}") Duration sendTimeout,
			@Value("${app.outbox.keep-sent:P1D}") Duration keepSent,
			@Value("${app.outbox.poll-interval-ms:500}") long pollIntervalMs,
			@Value("${app.outbox.cleanup-interval:PT1H}") Duration cleanupInterval,
			@Value("${app.outbox.stop-wait:PT3S}") Duration stopWait,
			ObjectProvider<OutboxTracing> tracing) {
		return new OutboxRelay(outboxRepository, kafkaTemplate, transactionManager, batchSize, sendTimeout, keepSent,
				pollIntervalMs, cleanupInterval, stopWait, tracing.getIfAvailable(() -> OutboxTracing.NONE));
	}

	/** Only when Micrometer Tracing is present; the nested class keeps the Micrometer Tracing types out of the way when it does not. */
	@Configuration(proxyBeanMethods = false)
	@ConditionalOnClass(Tracer.class)
	static class OutboxTracingConfiguration {

		@Bean
		@ConditionalOnMissingBean(OutboxTracing.class)
		OutboxTracing outboxTracing(ObjectProvider<Tracer> tracer) {
			// Looked up lazily, so this does not depend on the order of the tracing auto-configurations.
			Tracer found = tracer.getIfAvailable();
			return found == null ? OutboxTracing.NONE : new MicrometerOutboxTracing(found);
		}

	}

	/**
	 * Like {@code @AutoConfigurationPackage(basePackageClasses = OutboxEvent.class)}, except that it does nothing when
	 * the application's own auto-configuration package already covers {@code com.instaklon.outbox} (the monolith's
	 * base package is {@code com.instaklon}). Registering a package inside another one makes Spring Data scan the same
	 * repository twice and fail with a bean definition override.
	 */
	static class OutboxPackageRegistrar implements ImportBeanDefinitionRegistrar {

		@Override
		public void registerBeanDefinitions(AnnotationMetadata importingClassMetadata, BeanDefinitionRegistry registry) {
			String ours = OutboxEvent.class.getPackageName();
			if (registeredPackages(registry).stream().anyMatch(existing -> ours.equals(existing) || ours.startsWith(existing + "."))) {
				return;
			}
			AutoConfigurationPackages.register(registry, ours);
		}

		/**
		 * The packages registered so far, read from the bean definition. They must not be read with
		 * {@code AutoConfigurationPackages.get(beanFactory)}: that creates the {@code BasePackages} singleton, a
		 * snapshot, and a package registered afterwards would never reach the repository scan.
		 */
		private static List<String> registeredPackages(BeanDefinitionRegistry registry) {
			String bean = AutoConfigurationPackages.class.getName();
			if (!registry.containsBeanDefinition(bean)) {
				return List.of();
			}
			ConstructorArgumentValues.ValueHolder holder = registry.getBeanDefinition(bean).getConstructorArgumentValues()
					.getIndexedArgumentValue(0, String[].class);
			return holder != null && holder.getValue() instanceof String[] packages ? List.of(packages) : List.of();
		}

	}

	/** The outbox gauges, read from the database when metrics are scraped. */
	@Configuration(proxyBeanMethods = false)
	@ConditionalOnClass({ MeterRegistry.class, MeterRegistryCustomizer.class })
	static class OutboxMetricsConfiguration {

		// The repository is looked up only when a gauge is read: the meter registry is created very early (Redis and
		// the database report to it), so asking for it here would make the registry wait on what waits on the registry.
		@Bean
		@ConditionalOnMissingBean(name = "outboxMetrics")
		MeterRegistryCustomizer<MeterRegistry> outboxMetrics(ObjectProvider<OutboxRepository> outbox) {
			return registry -> {
				Gauge.builder("instaklon.outbox.unsent.events", () -> outbox.getObject().countUnsent())
						.description("Events written to the outbox that have not reached Kafka yet")
						.register(registry);
				Gauge.builder("instaklon.outbox.oldest.unsent.age", () -> ageSeconds(outbox.getObject().oldestUnsentCreatedAt()))
						.baseUnit("seconds").description("How long the oldest unsent outbox event has been waiting")
						.register(registry);
			};
		}

		private static double ageSeconds(Instant since) {
			return since == null ? 0 : Duration.between(since, Instant.now()).toMillis() / 1000.0;
		}

	}

}
