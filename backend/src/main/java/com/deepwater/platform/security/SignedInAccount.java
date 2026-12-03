package com.deepwater.platform.security;

import java.util.Set;

/**
 * The person behind a request, resolved from their session token. Controllers receive it with
 * {@code @AuthenticationPrincipal SignedInAccount me} and pass {@code me.id()} to services, which scope every query
 * to that id (data-level authorization). Roles are for coarse checks such as {@code @PreAuthorize("hasRole('TEACHER')")}.
 */
public record SignedInAccount(String id, Set<Role> roles) {
    public enum Role {
        /** Every signed-in person. */
        LEARNER,
        /** The deployment's teacher account (DEEPWATER_TEACHER_EMAIL): reviews lessons and handwritten work. */
        TEACHER,
        /** The product owner (DEEPWATER_WORKSPACE_OWNER_EMAIL): the AI workspace and its tools. */
        OWNER
    }

    public SignedInAccount {
        roles = Set.copyOf(roles);
    }

    public boolean has(Role role) {
        return roles.contains(role);
    }
}
