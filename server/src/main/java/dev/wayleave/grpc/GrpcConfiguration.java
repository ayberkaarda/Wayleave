package dev.wayleave.grpc;

import io.grpc.ServerBuilder;
import java.util.concurrent.Executors;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.grpc.server.ServerBuilderCustomizer;

@Configuration(proxyBeanMethods = false)
class GrpcConfiguration {

    /** Calls wait for the database, so each has a thread of its own, as over HTTP. */
    @Bean
    <T extends ServerBuilder<T>> ServerBuilderCustomizer<T> virtualThreads() {
        return builder -> builder.executor(Executors.newVirtualThreadPerTaskExecutor());
    }
}
