package dev.wayleave.grpc;

import io.grpc.netty.NettyServerBuilder;
import java.util.concurrent.Executors;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.grpc.server.ServerBuilderCustomizer;

@Configuration(proxyBeanMethods = false)
class GrpcConfiguration {

    /** Each call looks up its key first, so one connection must not start any number of them. */
    private static final int MAX_CALLS = 100;

    /** Calls that are cancelled at once do not count as open, but cost the same. Ten per second are normal. */
    private static final int MAX_CANCELLED = 300;

    private static final int CANCELLED_WINDOW = 30;

    @Bean
    ServerBuilderCustomizer<NettyServerBuilder> limits() {
        return builder -> builder
                // Calls wait for the database, so each has a thread of its own, as over HTTP.
                .executor(Executors.newVirtualThreadPerTaskExecutor())
                .maxConcurrentCallsPerConnection(MAX_CALLS)
                .maxRstFramesPerWindow(MAX_CANCELLED, CANCELLED_WINDOW);
    }
}
