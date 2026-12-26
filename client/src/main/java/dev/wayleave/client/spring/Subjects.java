package dev.wayleave.client.spring;

import org.jspecify.annotations.Nullable;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;

/** Finds the subject for somebody who has signed in. */
@FunctionalInterface
public interface Subjects {

    /** The subject, for example {@code user:anna}, or null for nobody. */
    @Nullable
    String of(Authentication authentication);

    /** Uses the name of the authentication as the ID of an object of this type. */
    static Subjects named(String type) {
        return authentication -> {
            if (!authentication.isAuthenticated() || authentication instanceof AnonymousAuthenticationToken) {
                return null;
            }
            String name = authentication.getName();
            if (name.indexOf('#') >= 0) {
                // "user:anna#friend" would not be a user but everybody in a set.
                throw new IllegalArgumentException("The name of a user cannot contain #");
            }
            return type + ":" + name;
        };
    }
}
