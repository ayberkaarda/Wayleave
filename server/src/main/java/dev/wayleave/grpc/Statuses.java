package dev.wayleave.grpc;

import com.google.protobuf.Any;
import com.google.rpc.ErrorInfo;
import com.google.rpc.Status;
import dev.wayleave.web.Failures;
import io.grpc.Status.Code;
import io.grpc.StatusRuntimeException;
import io.grpc.protobuf.StatusProto;
import java.util.Map;
import org.springframework.http.ProblemDetail;

/** The same failures as over HTTP, with their code as the reason of an {@link ErrorInfo}. */
final class Statuses {

    private Statuses() {}

    static StatusRuntimeException of(Exception failure) {
        ProblemDetail problem = Failures.of(failure);
        Map<String, Object> properties = problem.getProperties();
        Object reason = properties == null ? null : properties.get("code");
        return StatusProto.toStatusRuntimeException(Status.newBuilder()
                .setCode(code(problem.getStatus()).value())
                .setMessage(String.valueOf(problem.getDetail()))
                .addDetails(Any.pack(ErrorInfo.newBuilder()
                        .setReason(String.valueOf(reason))
                        .setDomain("wayleave")
                        .build()))
                .build());
    }

    private static Code code(int http) {
        return switch (http) {
            case 400 -> Code.INVALID_ARGUMENT;
            case 401 -> Code.UNAUTHENTICATED;
            case 403 -> Code.PERMISSION_DENIED;
            case 404 -> Code.NOT_FOUND;
            // The state of the service stands in the way, and trying again does not help.
            case 409, 410, 422 -> Code.FAILED_PRECONDITION;
            case 429 -> Code.RESOURCE_EXHAUSTED;
            case 503 -> Code.UNAVAILABLE;
            default -> Code.INTERNAL;
        };
    }
}
