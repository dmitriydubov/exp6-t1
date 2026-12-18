package com.example.billing.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.billing.adapter.scheduling.OutboxPublishingJob;
import com.example.billing.adapter.scheduling.ReconciliationJob;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Transactional;

class PaymentLayeringTest {

    private static final Path MAIN = Path.of("src/main/java/com/example/billing");

    @Test
    @DisplayName("AC-40: the domain imports no Spring, Jackson, JDBC or HTTP; RestClient and gateway JSON stay in adapters")
    void layersKeepTheirDependencies() throws IOException {
        assertThat(importsMatching(MAIN.resolve("domain"),
                List.of("org.springframework", "tools.jackson", "com.fasterxml", "java.sql", "java.net.http")))
                .isEmpty();
        assertThat(importsMatching(MAIN.resolve("application"),
                List.of("org.springframework.web", "org.springframework.http", "tools.jackson", "java.net.http",
                        "org.springframework.jdbc")))
                .isEmpty();
    }

    @Test
    @DisplayName("AC-40: transactions open only in the write steps; orchestrators and jobs that call the gateway have none")
    void transactionsOnlyInWriteSteps() {
        List<Class<?>> steps = List.of(PaymentOpening.class, PaymentSettlement.class, RefundOpening.class,
                RefundSettlement.class, WebhookIntake.class);
        List<Class<?>> withoutTransactions = List.of(PaymentService.class, RefundService.class, GatewayCalls.class,
                ReconciliationService.class, StuckOperationResolver.class, WebhookService.class, GatewayRetrier.class,
                OutboxPublisher.class, PaymentQueries.class,
                ReconciliationJob.class, OutboxPublishingJob.class);

        steps.forEach(step -> assertThat(transactionalMethods(step)).as(step.getSimpleName()).isNotEmpty());
        withoutTransactions.forEach(type -> assertThat(transactionalMethods(type)).as(type.getSimpleName()).isEmpty());
        withoutTransactions.forEach(type -> assertThat(type.isAnnotationPresent(Transactional.class)).isFalse());
    }

    private static List<String> transactionalMethods(Class<?> type) {
        return Arrays.stream(type.getDeclaredMethods())
                .filter(method -> method.isAnnotationPresent(Transactional.class))
                .map(Method::getName)
                .toList();
    }

    private static List<String> importsMatching(Path directory, List<String> prefixes) throws IOException {
        try (Stream<Path> sources = Files.walk(directory)) {
            return sources.filter(path -> path.toString().endsWith(".java"))
                    .flatMap(PaymentLayeringTest::imports)
                    .filter(line -> prefixes.stream().anyMatch(prefix -> line.startsWith("import " + prefix)))
                    .toList();
        }
    }

    private static Stream<String> imports(Path source) {
        try {
            return Files.readAllLines(source).stream().filter(line -> line.startsWith("import "));
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
