package com.microcommerce.observability;

import ch.qos.logback.classic.LoggerContext;
import io.micrometer.observation.ObservationPredicate;
import io.micrometer.tracing.Tracer;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.instrumentation.logback.appender.v1_0.OpenTelemetryAppender;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication.Type;
import org.springframework.boot.actuate.autoconfigure.opentelemetry.OpenTelemetryAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Telemetria comum aos quatro serviços, equivalente ao {@code BuildingBlocks/Observability} da versão
 * .NET. A instrumentação em si é a do Spring Boot (Micrometer Observation): requisições HTTP de entrada
 * e saída, RabbitMQ, JDBC. Aqui fica só o que o Boot não decide sozinho:
 * <ul>
 *   <li>o que <b>não</b> deve virar trace nem métrica (health checks, polling do outbox);</li>
 *   <li>o envio dos logs do Logback por OTLP.</li>
 * </ul>
 */
@AutoConfiguration(after = OpenTelemetryAutoConfiguration.class)
public class ObservabilityAutoConfiguration {

    /**
     * Health checks e o Actuator são chamados a cada poucos segundos (Docker, Prometheus, front): ficam
     * fora dos traces e das métricas HTTP, para não distorcer taxa e latência.
     */
    static boolean isInfrastructurePath(String path) {
        return path != null && (path.startsWith("/health") || path.startsWith("/actuator"));
    }

    /**
     * Tarefas agendadas (o publicador do outbox consulta o banco a cada segundo) e consultas ao banco
     * fora de qualquer trace: sem este filtro, cada consulta do polling viraria um trace no Tempo
     * (dezenas de milhares por dia), escondendo os que importam. Consultas feitas dentro de uma
     * requisição, de um consumo ou de uma entrega do outbox têm um span ativo e são mantidas. É o mesmo
     * papel do DropOrphanDatabaseSpansProcessor do .NET.
     *
     * <p>O critério é o span ativo, e não a observação pai: uma consulta pode herdar uma observação que
     * não gera span (descartada por este mesmo filtro) e, sem span ativo, viraria um trace raiz.
     * As consultas da inicialização (Flyway, Hibernate) também ficam de fora.
     */
    @Bean
    ObservationPredicate ignoreBackgroundPolling(ObjectProvider<Tracer> tracer) {
        return (name, context) -> {
            if (name.equals("tasks.scheduled.execution")) {
                return false;
            }
            if (name.startsWith("jdbc.")) {
                var current = tracer.getIfAvailable();
                return current != null && current.currentSpan() != null;
            }
            return true;
        };
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnWebApplication(type = Type.SERVLET)
    static class ServletRequests {

        @Bean
        ObservationPredicate ignoreInfrastructureRequests() {
            return (name, context) -> !(context instanceof org.springframework.http.server.observation.ServerRequestObservationContext request
                    && isInfrastructurePath(request.getCarrier().getRequestURI()));
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnWebApplication(type = Type.REACTIVE)
    static class ReactiveRequests {

        @Bean
        ObservationPredicate ignoreInfrastructureRequests() {
            return (name, context) -> !(context instanceof org.springframework.http.server.reactive.observation.ServerRequestObservationContext request
                    && isInfrastructurePath(request.getCarrier().getPath().value()));
        }
    }

    /**
     * Liga o Logback ao OpenTelemetry: cada log também sai por OTLP (destino: Loki, pelo Collector),
     * com o trace e o span correntes. Do MDC vão como atributos só os identificadores do projeto.
     * Sem {@code management.otlp.logging.endpoint}, nada é exportado (ex.: testes).
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(OpenTelemetryAppender.class)
    static class OtlpLogs {

        private static final Logger log = LoggerFactory.getLogger(OtlpLogs.class);

        @Bean
        @ConditionalOnBean(OpenTelemetry.class)
        InitializingBean openTelemetryLogbackAppender(OpenTelemetry openTelemetry) {
            return () -> {
                if (!(LoggerFactory.getILoggerFactory() instanceof LoggerContext context)) {
                    log.warn("Logback não é o backend do SLF4J; logs não serão exportados por OTLP");
                    return;
                }
                var root = context.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
                if (root.getAppender("OTEL") == null) {
                    var appender = new OpenTelemetryAppender();
                    appender.setContext(context);
                    appender.setName("OTEL");
                    appender.setCaptureMdcAttributes("correlationId,eventId,orderId");
                    appender.start();
                    root.addAppender(appender);
                }
                OpenTelemetryAppender.install(openTelemetry);
            };
        }
    }
}
