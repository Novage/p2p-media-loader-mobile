package com.novage.p2pml.http

import io.ktor.client.plugins.api.SendingRequest
import io.ktor.client.plugins.api.createClientPlugin
import io.ktor.http.HttpHeaders
import io.ktor.util.AttributeKey

// The host that the app gave the request's headers for: a redirect keeps the attributes.
private val FirstHost = AttributeKey<String>("FirstHost")

/**
 * Removes the `Cookie` header when a redirect leads to another host, as a browser does not send a
 * cookie to a host that it is not for. Ktor removes only `Authorization` then. A subdomain is
 * another host too: the header does not say if the cookie is for the whole domain.
 */
internal val CookieHost =
    createClientPlugin("CookieHost") {
        on(SendingRequest) { request, _ ->
            val host = request.url.host.lowercase()
            if (request.attributes.computeIfAbsent(FirstHost) { host } != host) {
                request.headers.remove(HttpHeaders.Cookie)
            }
        }
    }
