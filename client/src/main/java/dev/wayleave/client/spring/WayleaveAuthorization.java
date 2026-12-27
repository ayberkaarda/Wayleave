package dev.wayleave.client.spring;

import dev.wayleave.client.WayleaveClient;
import dev.wayleave.client.WayleaveException;
import java.io.Serializable;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.AuthorizationServiceException;
import org.springframework.security.access.PermissionEvaluator;
import org.springframework.security.authentication.AuthenticationTrustResolver;
import org.springframework.security.authentication.AuthenticationTrustResolverImpl;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;

/**
 * Answers {@code hasPermission(...)} in annotations and rules for URLs by asking Wayleave.
 *
 * <p>Without an answer it throws an {@link AuthorizationServiceException}, which Spring Security treats as "access
 * denied". The same happens if nobody has signed in. Returning false would not be safe: {@code !hasPermission(...)} would turn it into "allowed".
 */
public final class WayleaveAuthorization implements PermissionEvaluator {

    private static final Pattern VARIABLE = Pattern.compile("\\{([^}]+)}");

    private static final AuthenticationTrustResolver TRUST = new AuthenticationTrustResolverImpl();

    private final WayleaveClient client;
    private final Subjects subjects;

    /** Uses the name of who has signed in as the ID of a {@code user}. */
    public WayleaveAuthorization(WayleaveClient client) {
        this(client, Subjects.named("user"));
    }

    public WayleaveAuthorization(WayleaveClient client, Subjects subjects) {
        this.client = client;
        this.subjects = subjects;
    }

    /** For {@code hasPermission('document:roadmap', 'view')}. The object must be written as {@code type:id}. */
    @Override
    public boolean hasPermission(Authentication authentication, @Nullable Object resource, Object permission) {
        if (!(resource instanceof CharSequence text)) {
            throw new AuthorizationServiceException("A resource is written as type:id");
        }
        return check(authentication, text.toString(), permission);
    }

    /** For {@code hasPermission(#id, 'document', 'view')}. */
    @Override
    public boolean hasPermission(
            Authentication authentication, @Nullable Serializable id, @Nullable String type, Object permission) {
        if (id == null || type == null) {
            // As text it would be the object or the type "null", which nobody meant.
            throw new AuthorizationServiceException("There is no type or no ID to ask about");
        }
        return check(authentication, type + ":" + id, permission);
    }

    /**
     * A rule for URLs: {@code requestMatchers("/documents/{id}").access(wayleave.allows("document:{id}", "view"))}.
     *
     * @param resource with the variables of the URL pattern in braces
     */
    public AuthorizationManager<RequestAuthorizationContext> allows(String resource, String permission) {
        return (Supplier<? extends @Nullable Authentication> authentication, RequestAuthorizationContext request) ->
                new AuthorizationDecision(check(authentication.get(), fill(resource, request), permission));
    }

    private static String fill(String resource, RequestAuthorizationContext request) {
        Matcher matcher = VARIABLE.matcher(resource);
        return matcher.replaceAll(match -> {
            String value = request.getVariables().get(match.group(1));
            if (value == null) {
                throw new AuthorizationServiceException("The URL pattern has no variable " + match.group(1));
            }
            return Matcher.quoteReplacement(value);
        });
    }

    private boolean check(@Nullable Authentication authentication, String resource, Object permission) {
        try {
            // Checked here and not only by who maps the names, because everybody can write such a mapping.
            String subject = TRUST.isAuthenticated(authentication) ? subjects.of(authentication) : null;
            if (subject == null) {
                throw new AccessDeniedException("Nobody has signed in");
            }
            return client.check(resource, permission.toString(), subject).allowed();
        } catch (WayleaveException | IllegalArgumentException e) {
            throw new AuthorizationServiceException("Wayleave could not answer: " + e.getMessage(), e);
        }
    }
}
