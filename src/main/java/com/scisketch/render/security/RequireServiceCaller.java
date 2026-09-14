package com.scisketch.render.security;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Declares which internal service is expected to call this controller or handler method.
 * Checked by {@link RequireServiceCallerInterceptor} against the caller identity that {@link
 * com.scisketch.render.filter.InternalAuthFilter} already verified from the signed service token
 * -- this annotation only says who SHOULD be calling, it doesn't itself verify anything.
 */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
public @interface RequireServiceCaller {
    String value();
}
