package dev.wayleave.grpc;

import dev.wayleave.api.v1.AuthorizationGrpc;
import dev.wayleave.tenants.ApiKeys;
import dev.wayleave.tenants.Caller;
import dev.wayleave.tenants.Role;
import dev.wayleave.web.ApiException;
import io.grpc.Context;
import io.grpc.Contexts;
import io.grpc.Metadata;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.StatusRuntimeException;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.grpc.server.GlobalServerInterceptor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.CannotCreateTransactionException;

/** Every call needs an API key with the role for what it does, as over HTTP (docs/adr/0003). */
@Component
@GlobalServerInterceptor
class KeyInterceptor implements ServerInterceptor {

    private static final Logger LOG = LoggerFactory.getLogger(KeyInterceptor.class);

    static final Context.Key<Caller> CALLER = Context.key("caller");

    private static final Metadata.Key<String> AUTHORIZATION =
            Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);
    private static final String BEARER = "Bearer ";

    /** What is not in here is refused. */
    private static final Map<String, Role> NEEDED = Map.of(
            AuthorizationGrpc.getCheckMethod().getFullMethodName(), Role.READER,
            AuthorizationGrpc.getListResourcesMethod().getFullMethodName(), Role.READER,
            AuthorizationGrpc.getListSubjectsMethod().getFullMethodName(), Role.READER,
            AuthorizationGrpc.getWatchMethod().getFullMethodName(), Role.READER,
            AuthorizationGrpc.getWriteMethod().getFullMethodName(), Role.WRITER);

    private final ApiKeys keys;

    KeyInterceptor(ApiKeys keys) {
        this.keys = keys;
    }

    @Override
    public <Q, A> ServerCall.Listener<Q> interceptCall(
            ServerCall<Q, A> call, Metadata headers, ServerCallHandler<Q, A> next) {
        Caller caller;
        try {
            caller = caller(headers.get(AUTHORIZATION));
            Role needed = NEEDED.get(call.getMethodDescriptor().getFullMethodName());
            if (needed == null || caller.role().compareTo(needed) < 0) {
                throw new ApiException(HttpStatus.FORBIDDEN, "forbidden", "The API key does not allow this.");
            }
        } catch (ApiException e) {
            StatusRuntimeException failure = Statuses.of(e);
            Metadata trailers = failure.getTrailers();
            call.close(failure.getStatus(), trailers == null ? new Metadata() : trailers);
            return new ServerCall.Listener<>() {};
        }
        return Contexts.interceptCall(Context.current().withValue(CALLER, caller), call, headers, next);
    }

    private Caller caller(String header) {
        Optional<Caller> caller;
        try {
            caller = Optional.ofNullable(header)
                    .filter(text -> text.startsWith(BEARER))
                    .flatMap(text -> keys.caller(text.substring(BEARER.length())));
        } catch (DataAccessException | CannotCreateTransactionException e) {
            LOG.warn("Could not look up an API key: {}", e.getMessage());
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "busy", "The key cannot be checked now.");
        }
        return caller.orElseThrow(
                () -> new ApiException(HttpStatus.UNAUTHORIZED, "unauthenticated", "A valid API key is required."));
    }
}
