package com.sympauthy.it

import com.sympauthy.testcontainers.flow.InteractiveFlowRegistry
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.util.Base64

/**
 * GETs [url] without following a redirect, accepting JSON unless [headers] name another type; each of [headers]
 * replaces the header of its name.
 */
fun httpGet(
    url: String,
    headers: Map<String, String> = emptyMap(),
): HttpResponse<String> = send(HttpRequest.newBuilder(URI.create(url)).GET(), headers)

/** POSTs [body] as [contentType] to [url], without following a redirect. */
fun httpPost(
    url: String,
    contentType: String,
    body: String,
): HttpResponse<String> = send(
    HttpRequest.newBuilder(URI.create(url)).POST(HttpRequest.BodyPublishers.ofString(body)),
    mapOf("Content-Type" to contentType),
)

/** POSTs [form] form-encoded to [url] beside [headers], without following a redirect. */
fun httpPostForm(
    url: String,
    form: Map<String, String>,
    headers: Map<String, String> = emptyMap(),
): HttpResponse<String> = send(
    HttpRequest.newBuilder(URI.create(url)).POST(HttpRequest.BodyPublishers.ofString(query(form))),
    mapOf("Content-Type" to "application/x-www-form-urlencoded") + headers,
)

/** The `Location` this response carries, or null where it carries none. */
val HttpResponse<String>.location: String?
    get() = headers().firstValue("Location").orElse(null)

/**
 * The `Authorization: Basic` header authenticating [registry]'s own client, which has to be a confidential one,
 * its id and secret each form-encoded as RFC 6749 §2.3.1 requires.
 */
fun basicAuth(registry: InteractiveFlowRegistry): Map<String, String> {
    val credentials = encode(registry.clientId()) + ":" + encode(requireSecret(registry))
    return mapOf(
        "Authorization" to "Basic " + Base64.getEncoder()
            .encodeToString(credentials.toByteArray(StandardCharsets.UTF_8)),
    )
}

/** The secret of [registry]'s client, or a failure saying a public client holds none. */
fun requireSecret(registry: InteractiveFlowRegistry): String =
    checkNotNull(registry.clientSecret()) { "a public client has no secret to authenticate with" }

fun encode(value: String): String = URLEncoder.encode(value, StandardCharsets.UTF_8)

/** The value of query parameter [name] in [url] (decoded), or null if absent. */
fun queryParam(url: String, name: String): String? = queryParams(url)[name]

/** The decoded query parameters of [url], in order. */
private fun queryParams(url: String): Map<String, String> {
    val query = URI.create(url).rawQuery ?: return emptyMap()
    return query.split("&").filter { it.isNotEmpty() }.associate { pair ->
        val separator = pair.indexOf('=')
        val key = if (separator < 0) pair else pair.substring(0, separator)
        val value = if (separator < 0) "" else pair.substring(separator + 1)
        URLDecoder.decode(key, StandardCharsets.UTF_8) to URLDecoder.decode(value, StandardCharsets.UTF_8)
    }
}

/** [params] form-encoded, in order: a query string without its `?`, or the body of a form. */
fun query(params: Map<String, String>): String =
    params.entries.joinToString("&") { (key, value) -> "${encode(key)}=${encode(value)}" }

private fun send(request: HttpRequest.Builder, headers: Map<String, String>): HttpResponse<String> =
    client.send(
        request.header("Accept", "application/json")
            .apply { headers.forEach { (name, value) -> setHeader(name, value) } }
            .build(),
        HttpResponse.BodyHandlers.ofString(),
    )

/**
 * An HTTP client that does not follow redirects, so a `303` is an outcome a scenario can assert on rather than a
 * hop it is carried through.
 */
private val client: HttpClient = HttpClient.newBuilder()
    .followRedirects(HttpClient.Redirect.NEVER)
    .build()
