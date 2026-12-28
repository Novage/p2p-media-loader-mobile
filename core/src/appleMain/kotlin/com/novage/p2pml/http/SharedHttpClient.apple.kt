@file:OptIn(ExperimentalForeignApi::class, UnsafeNumber::class)

package com.novage.p2pml.http

import com.novage.p2pml.core.ioDispatcher
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.darwin.Darwin
import io.ktor.client.engine.darwin.KtorNSURLSessionDelegate
import io.ktor.client.plugins.api.SendingRequest
import io.ktor.client.plugins.api.createClientPlugin
import io.ktor.http.HttpHeaders
import kotlin.time.Duration
import kotlin.time.DurationUnit
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.UnsafeNumber
import kotlinx.cinterop.convert
import platform.Foundation.NSData
import platform.Foundation.NSError
import platform.Foundation.NSHTTPURLResponse
import platform.Foundation.NSURLRequest
import platform.Foundation.NSURLResponse
import platform.Foundation.NSURLSession
import platform.Foundation.NSURLSessionConfiguration
import platform.Foundation.NSURLSessionDataDelegateProtocol
import platform.Foundation.NSURLSessionDataTask
import platform.Foundation.NSURLSessionResponseAllow
import platform.Foundation.NSURLSessionResponseCancel
import platform.Foundation.NSURLSessionResponseDisposition
import platform.Foundation.NSURLSessionTask
import platform.Foundation.NSURLSessionWebSocketCloseCode
import platform.Foundation.NSURLSessionWebSocketDelegateProtocol
import platform.Foundation.NSURLSessionWebSocketTask
import platform.darwin.NSObject

// Far more than its short tasks need.
private const val CLIENT_THREADS = 64

internal actual fun platformHttpClient(
    readTimeout: Duration,
    configure: HttpClientConfig<*>.() -> Unit,
): HttpClient =
    HttpClient(Darwin) {
        configure()
        install(UrlEscapes)
        install(WholeRanges)
        engine {
            dispatcher = ioDispatcher.limitedParallelism(CLIENT_THREADS)
            // Nothing on the disk, and nothing that the app's own requests share.
            val configuration =
                NSURLSessionConfiguration.ephemeralSessionConfiguration.apply {
                    HTTPCookieStorage = null
                    URLCache = null
                    // Each connection until its body ends; iOS has 4 by default.
                    HTTPMaximumConnectionsPerHost = MAX_REQUESTS_PER_HOST.convert()
                    // Also before the connection is open: there is no other limit for that.
                    timeoutIntervalForRequest = readTimeout.toDouble(DurationUnit.SECONDS)
                }
            val delegate = KtorNSURLSessionDelegate()
            usePreconfiguredSession(
                NSURLSession.sessionWithConfiguration(configuration, ResponseCheck(delegate), null),
                delegate,
            )
        }
    }

/**
 * Asks for no compression with `Range`, as OkHttp and browsers do. Apple's client asks for gzip
 * also then, and takes a cut piece of a gzip stream for a whole body. It decodes what a player
 * asked for too, so the player's own `Accept-Encoding` does not stay.
 */
private val WholeRanges =
    createClientPlugin("WholeRanges") {
        on(SendingRequest) { request, _ ->
            val headers = request.headers
            if (HttpHeaders.Range in headers) {
                headers[HttpHeaders.AcceptEncoding] = "identity"
            }
        }
    }

/**
 * Ktor's delegate, after a check of each response. A header that Ktor refuses, such as a name with
 * a space, and a response that is not HTTP, after a redirect to `data:` or `file:`, make its
 * delegate throw, and an exception in a call from Apple's code ends the app. With the check, only
 * the request fails. A call that is not here has the system's default, as with Ktor's own delegate:
 * an authentication challenge.
 */
private class ResponseCheck(private val ktor: KtorNSURLSessionDelegate) :
    NSObject(), NSURLSessionDataDelegateProtocol, NSURLSessionWebSocketDelegateProtocol {
    override fun URLSession(
        session: NSURLSession,
        dataTask: NSURLSessionDataTask,
        didReceiveResponse: NSURLResponse,
        completionHandler: (NSURLSessionResponseDisposition) -> Unit,
    ) {
        val headers = (didReceiveResponse as? NSHTTPURLResponse)?.allHeaderFields
        val isValid = runCatching {
            for ((name, value) in requireNotNull(headers)) {
                HttpHeaders.checkHeaderName(name as String)
                HttpHeaders.checkHeaderValue(value as String)
            }
        }
            .isSuccess
        completionHandler(if (isValid) NSURLSessionResponseAllow else NSURLSessionResponseCancel)
    }

    override fun URLSession(
        session: NSURLSession,
        dataTask: NSURLSessionDataTask,
        didReceiveData: NSData,
    ) = ktor.URLSession(session, dataTask = dataTask, didReceiveData = didReceiveData)

    override fun URLSession(
        session: NSURLSession,
        task: NSURLSessionTask,
        didCompleteWithError: NSError?,
    ) = ktor.URLSession(session, task = task, didCompleteWithError = didCompleteWithError)

    override fun URLSession(
        session: NSURLSession,
        task: NSURLSessionTask,
        willPerformHTTPRedirection: NSHTTPURLResponse,
        newRequest: NSURLRequest,
        completionHandler: (NSURLRequest?) -> Unit,
    ) =
        ktor.URLSession(
            session,
            task = task,
            willPerformHTTPRedirection = willPerformHTTPRedirection,
            newRequest = newRequest,
            completionHandler = completionHandler,
        )

    override fun URLSession(
        session: NSURLSession,
        webSocketTask: NSURLSessionWebSocketTask,
        didOpenWithProtocol: String?,
    ) =
        ktor.URLSession(
            session,
            webSocketTask = webSocketTask,
            didOpenWithProtocol = didOpenWithProtocol,
        )

    override fun URLSession(
        session: NSURLSession,
        webSocketTask: NSURLSessionWebSocketTask,
        didCloseWithCode: NSURLSessionWebSocketCloseCode,
        reason: NSData?,
    ) =
        ktor.URLSession(
            session,
            webSocketTask = webSocketTask,
            didCloseWithCode = didCloseWithCode,
            reason = reason,
        )
}
