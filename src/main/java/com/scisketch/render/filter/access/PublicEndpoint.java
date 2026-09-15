package com.scisketch.render.filter.access;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a controller method (or an entire controller, at class level) as never requiring
 * authentication -- {@link com.scisketch.render.filter.SecurityFilter} skips it entirely (no
 * decode attempt) and Spring Security's authorization layer always permits it. This is the
 * single source of truth for "this endpoint is public": annotate the endpoint and nothing else
 * needs to change -- see {@link GuestAccessResolver}.
 *
 * Use this for endpoints with no meaningful concept of a caller at all (signup, login, OAuth
 * entry points) or ones secured by a completely different mechanism (internal shared-secret
 * calls, signed download tokens). For an endpoint that should still recognize a caller *when*
 * one is present but never reject an anonymous one, use {@link GuestAccessible} instead.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target({ ElementType.METHOD, ElementType.TYPE })
public @interface PublicEndpoint {
}
