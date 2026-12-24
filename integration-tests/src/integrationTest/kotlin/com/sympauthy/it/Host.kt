package com.sympauthy.it

import com.sun.net.httpserver.HttpHandler
import com.sun.net.httpserver.HttpServer
import org.testcontainers.Testcontainers
import java.net.InetSocketAddress
import java.net.URI

/** The image [withImageHost] serves. */
const val SVG = """<svg xmlns="http://www.w3.org/2000/svg"><title>Acme</title></svg>"""

/**
 * Runs [block] with the address of [path] on a host on this machine, reachable from the containers started in it,
 * which answers each request there with [handler].
 */
fun withHost(path: String, handler: HttpHandler, block: (String) -> Unit) {
    val server = HttpServer.create(InetSocketAddress(0), 0)
    server.createContext(path, handler)
    server.start()
    try {
        Testcontainers.exposeHostPorts(server.address.port)
        block("http://host.testcontainers.internal:${server.address.port}$path")
    } finally {
        server.stop(0)
    }
}

/**
 * Runs [block] with the address of an image on a host as [withHost] starts it, which answers [SVG] under the
 * status [status] gives, handing each request's address to [onRequest].
 */
fun withImageHost(status: () -> Int, onRequest: (URI) -> Unit = {}, block: (String) -> Unit) =
    withHost("/logo.svg", { exchange ->
        onRequest(exchange.requestURI)
        val body = SVG.toByteArray()
        exchange.sendResponseHeaders(status(), body.size.toLong())
        exchange.responseBody.use { it.write(body) }
    }, block)
