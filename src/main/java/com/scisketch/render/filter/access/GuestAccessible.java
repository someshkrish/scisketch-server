package com.scisketch.render.filter.access;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a controller method (or an entire controller, at class level) as soft-auth: if a valid
 * session cookie is presented, {@link com.scisketch.render.filter.SecurityFilter} authenticates
 * it normally (populating {@code SecurityContextHolder}/{@code CurrentOrgContext} as usual), but
 * a missing or invalid token never causes a 401 -- the request proceeds with a null principal
 * instead. Spring Security's authorization layer always permits it, same as {@link PublicEndpoint};
 * the difference from that annotation is purely whether the filter *attempts* authentication.
 *
 * Use this for endpoints that should behave differently for a logged-in caller (e.g. resolving
 * their active org) but must still work for a fully anonymous one. The handler method is
 * responsible for its own null-{@code userId} handling -- this annotation only controls whether
 * the filter rejects the request, not what the controller does with an absent principal.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target({ ElementType.METHOD, ElementType.TYPE })
public @interface GuestAccessible {
}
