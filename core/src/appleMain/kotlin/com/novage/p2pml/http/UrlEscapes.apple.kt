package com.novage.p2pml.http

import io.ktor.client.plugins.api.SendingRequest
import io.ktor.client.plugins.api.createClientPlugin
import platform.Foundation.NSCharacterSet
import platform.Foundation.NSMutableCharacterSet
import platform.Foundation.NSString
import platform.Foundation.URLPathAllowedCharacterSet
import platform.Foundation.URLQueryAllowedCharacterSet
import platform.Foundation.stringByAddingPercentEncodingWithAllowedCharacters

/**
 * Escapes what Apple's URL does not take raw, such as `[` in a query, and changes nothing else. In
 * a query with one such character, Ktor's Darwin engine writes all of it again, and `%2B` becomes
 * `+`, which breaks a signed URL. The path has the same rule.
 */
internal val UrlEscapes =
    createClientPlugin("UrlEscapes") {
        on(SendingRequest) { request, _ ->
            val url = request.url
            url.encodedPathSegments = url.encodedPathSegments.map { it.escaped(inPath) }
            val query = url.encodedParameters.build()
            url.encodedParameters.clear()
            query.forEach { name, values ->
                url.encodedParameters.appendAll(
                    name.escaped(inQuery),
                    values.map { it.escaped(inQuery) },
                )
            }
        }
    }

// ";" is in no such set of an old iOS, and Ktor adds it too.
private val inPath = NSCharacterSet.URLPathAllowedCharacterSet.with("%;")
private val inQuery = NSCharacterSet.URLQueryAllowedCharacterSet.with("%")

private fun NSCharacterSet.with(characters: String): NSCharacterSet =
    (mutableCopy() as NSMutableCharacterSet).apply { addCharactersInString(characters) }

@Suppress("CAST_NEVER_SUCCEEDS") // The compiler does not know that a String is an NSString.
private fun String.escaped(allowed: NSCharacterSet): String =
    checkNotNull((this as NSString).stringByAddingPercentEncodingWithAllowedCharacters(allowed))
