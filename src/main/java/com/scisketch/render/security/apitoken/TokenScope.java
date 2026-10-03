package com.scisketch.render.security.apitoken;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Opts a controller method (or a whole controller) in to API-token access and names the scope
 * required. An endpoint WITHOUT this annotation is unreachable with an API token -- that default
 * deny is deliberate: a new endpoint is never exposed to the MCP server by accident. Cookie
 * sessions are unaffected. See {@link TokenScopeResolver} for the enforcement.
 *
 * <p>The method-level annotation wins over the class-level one. Do not put this on sharing,
 * publishing, organization, cloud-connection, account or auth-mutating endpoints.</p>
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ ElementType.METHOD, ElementType.TYPE })
public @interface TokenScope {
    /**
     * "Any valid token may reach this handler; the handler enforces finer scopes itself." Exists only
     * for the MCP endpoint, which multiplexes many tools behind one URL and checks each tool's scope.
     * Nothing else may use it (guarded by a test) -- an endpoint annotated with it is NOT scope-checked here.
     */
    String ANY = "*";

    /** One scope string from {@link ApiScope}, e.g. {@code "sketch:read"}. */
    String value();
}
