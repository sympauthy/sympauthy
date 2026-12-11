package com.sympauthy.api.ssf

import com.sympauthy.api.BODY_TOO_LARGE_RESPONSE_DESCRIPTION
import com.sympauthy.api.RETRY_AFTER_HEADER_DESCRIPTION
import com.sympauthy.api.SSF_SURFACE
import com.sympauthy.api.UNAUTHORIZED_RESPONSE_DESCRIPTION
import com.sympauthy.api.exception.LocalizedHttpException
import com.sympauthy.api.exception.httpExceptionOf
import com.sympauthy.api.exception.recoverableHttpExceptionOf
import com.sympauthy.api.orNotFound
import com.sympauthy.business.scope.BuiltInClientScopeId
import com.sympauthy.business.sharedsignals.SharedSignalsStream
import com.sympauthy.business.sharedsignals.SharedSignalsStreamManager
import com.sympauthy.business.sharedsignals.VerificationRequestResult
import com.sympauthy.config.auth.AuthConfig
import com.sympauthy.config.auth.orThrow
import com.sympauthy.security.SecurityRule.CLIENT_SSF_STREAM_READ
import com.sympauthy.security.clientAuthentication
import io.micronaut.http.HttpHeaders.RETRY_AFTER
import io.micronaut.http.HttpResponse
import io.micronaut.http.HttpStatus.BAD_REQUEST
import io.micronaut.http.HttpStatus.FORBIDDEN
import io.micronaut.http.HttpStatus.NOT_FOUND
import io.micronaut.http.HttpStatus.NO_CONTENT
import io.micronaut.http.HttpStatus.TOO_MANY_REQUESTS
import io.micronaut.http.MediaType.APPLICATION_JSON
import io.micronaut.http.annotation.Body
import io.micronaut.http.annotation.Controller
import io.micronaut.http.annotation.Delete
import io.micronaut.http.annotation.Get
import io.micronaut.http.annotation.Patch
import io.micronaut.http.annotation.Post
import io.micronaut.http.annotation.Put
import io.micronaut.http.annotation.QueryValue
import io.micronaut.http.annotation.Status
import io.micronaut.security.annotation.Secured
import io.micronaut.security.authentication.Authentication
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.headers.Header
import io.swagger.v3.oas.annotations.media.ArraySchema
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.security.SecurityRequirement
import jakarta.inject.Inject

/**
 * The stream endpoints of OpenID Shared Signals Framework 1.0 §8, through which a client reads its own stream and asks
 * for a verification event. Every route answers the client the token was issued to, and about its stream alone.
 *
 * Every route is answered `404` while this server transmits no stream, and everything that would change a stream is
 * answered `403`, since a stream is the configuration's — see `docs/design/shared-signals.md`.
 */
@Controller(SSF_SURFACE)
@Secured(CLIENT_SSF_STREAM_READ)
@SecurityRequirement(name = "client", scopes = [BuiltInClientScopeId.SSF_STREAM_READ])
class SharedSignalsStreamController(
    @Inject private val streamManager: SharedSignalsStreamManager,
    @Inject private val streamMapper: StreamConfigurationResourceMapper,
    @Inject private val uncheckedAuthConfig: AuthConfig
) {

    @Operation(
        description = "Read the configuration of this client's stream, §8.1.1.2. Without `stream_id`, a list " +
            "holding this client's stream, empty where it has none; with it, that stream.",
        tags = ["ssf"],
        responses = [
            ApiResponse(
                responseCode = "200",
                description = "The stream, or the list of this client's streams.",
                content = [
                    Content(
                        mediaType = APPLICATION_JSON,
                        schema = Schema(
                            oneOf = [StreamConfigurationResource::class, StreamConfigurationListSchema::class]
                        )
                    )
                ]
            ),
            ApiResponse(responseCode = "401", description = UNAUTHORIZED_RESPONSE_DESCRIPTION),
            ApiResponse(responseCode = "403", description = FORBIDDEN_RESPONSE_DESCRIPTION),
            ApiResponse(responseCode = "404", description = STREAM_NOT_FOUND_RESPONSE_DESCRIPTION)
        ]
    )
    @Get(STREAM_PATH)
    suspend fun getStreamConfiguration(
        authentication: Authentication,
        @QueryValue("stream_id") @Parameter(description = STREAM_ID_PARAMETER_DESCRIPTION) streamId: String?
    ): HttpResponse<*> {
        checkTransmitting()
        val stream = streamManager.findStreamOrNull(authentication.clientAuthentication.client)
        val issuer = uncheckedAuthConfig.orThrow().issuer
        if (streamId == null) {
            return HttpResponse.ok(listOfNotNull(stream?.let { streamMapper.toResource(it, issuer) }))
        }
        return HttpResponse.ok(streamMapper.toResource(stream.named(streamId), issuer))
    }

    @Operation(
        description = "Create a stream, §8.1.1.1. Always refused: every stream is declared in this server's " +
            "configuration.",
        tags = ["ssf"],
        responses = [
            ApiResponse(responseCode = "401", description = UNAUTHORIZED_RESPONSE_DESCRIPTION),
            ApiResponse(
                responseCode = "403",
                description = FORBIDDEN_RESPONSE_DESCRIPTION + "\n" + READ_ONLY_RESPONSE_DESCRIPTION
            ),
            ApiResponse(responseCode = "404", description = NOT_TRANSMITTING_RESPONSE_DESCRIPTION)
        ]
    )
    @Post(STREAM_PATH)
    suspend fun createStream(): HttpResponse<Unit> = refuseChange()

    @Operation(
        description = "Replace a stream, §8.1.1.4. Always refused: every stream is declared in this server's " +
            "configuration.",
        tags = ["ssf"],
        responses = [
            ApiResponse(responseCode = "401", description = UNAUTHORIZED_RESPONSE_DESCRIPTION),
            ApiResponse(
                responseCode = "403",
                description = FORBIDDEN_RESPONSE_DESCRIPTION + "\n" + READ_ONLY_RESPONSE_DESCRIPTION
            ),
            ApiResponse(responseCode = "404", description = NOT_TRANSMITTING_RESPONSE_DESCRIPTION)
        ]
    )
    @Put(STREAM_PATH)
    suspend fun replaceStream(): HttpResponse<Unit> = refuseChange()

    @Operation(
        description = "Update a stream, §8.1.1.3. Always refused: every stream is declared in this server's " +
            "configuration.",
        tags = ["ssf"],
        responses = [
            ApiResponse(responseCode = "401", description = UNAUTHORIZED_RESPONSE_DESCRIPTION),
            ApiResponse(
                responseCode = "403",
                description = FORBIDDEN_RESPONSE_DESCRIPTION + "\n" + READ_ONLY_RESPONSE_DESCRIPTION
            ),
            ApiResponse(responseCode = "404", description = NOT_TRANSMITTING_RESPONSE_DESCRIPTION)
        ]
    )
    @Patch(STREAM_PATH)
    suspend fun updateStream(): HttpResponse<Unit> = refuseChange()

    @Operation(
        description = "Delete a stream, §8.1.1.5. Always refused: every stream is declared in this server's " +
            "configuration.",
        tags = ["ssf"],
        responses = [
            ApiResponse(responseCode = "401", description = UNAUTHORIZED_RESPONSE_DESCRIPTION),
            ApiResponse(
                responseCode = "403",
                description = FORBIDDEN_RESPONSE_DESCRIPTION + "\n" + READ_ONLY_RESPONSE_DESCRIPTION
            ),
            ApiResponse(responseCode = "404", description = NOT_TRANSMITTING_RESPONSE_DESCRIPTION)
        ]
    )
    @Delete(STREAM_PATH)
    suspend fun deleteStream(): HttpResponse<Unit> = refuseChange()

    @Operation(
        description = "Read the status of this client's stream, §8.1.2.1. A stream is always enabled.",
        tags = ["ssf"],
        responses = [
            ApiResponse(responseCode = "200", description = "The status of the stream."),
            ApiResponse(responseCode = "400", description = STREAM_ID_MISSING_RESPONSE_DESCRIPTION),
            ApiResponse(responseCode = "401", description = UNAUTHORIZED_RESPONSE_DESCRIPTION),
            ApiResponse(responseCode = "403", description = FORBIDDEN_RESPONSE_DESCRIPTION),
            ApiResponse(responseCode = "404", description = STREAM_NOT_FOUND_RESPONSE_DESCRIPTION)
        ]
    )
    @Get(STATUS_PATH)
    suspend fun getStreamStatus(
        authentication: Authentication,
        @QueryValue("stream_id") @Parameter(description = STREAM_ID_PARAMETER_DESCRIPTION) streamId: String?
    ): StreamStatusResource {
        checkTransmitting()
        val stream = findStream(authentication, streamId)
        return StreamStatusResource(streamId = stream.id, status = ENABLED)
    }

    @Operation(
        description = "Update the status of a stream, §8.1.2.2. Always refused: a stream is never paused nor " +
            "disabled.",
        tags = ["ssf"],
        responses = [
            ApiResponse(responseCode = "401", description = UNAUTHORIZED_RESPONSE_DESCRIPTION),
            ApiResponse(
                responseCode = "403",
                description = FORBIDDEN_RESPONSE_DESCRIPTION + "\n" + READ_ONLY_RESPONSE_DESCRIPTION
            ),
            ApiResponse(responseCode = "404", description = NOT_TRANSMITTING_RESPONSE_DESCRIPTION)
        ]
    )
    @Post(STATUS_PATH)
    suspend fun updateStreamStatus(): HttpResponse<Unit> = refuseChange()

    @Operation(
        description = "Ask for a verification event to be pushed to this client's stream, §8.1.4.2, carrying the " +
            "`state` sent. One is accepted per stream every `min_verification_interval` seconds, whichever " +
            "instance of this server is asked.",
        tags = ["ssf"],
        responses = [
            ApiResponse(responseCode = "204", description = "The verification event is queued."),
            ApiResponse(
                responseCode = "400",
                description = STREAM_ID_MISSING_RESPONSE_DESCRIPTION +
                    "\n- `ssf.verification.state_too_long`: `state` is longer than 512 characters."
            ),
            ApiResponse(responseCode = "401", description = UNAUTHORIZED_RESPONSE_DESCRIPTION),
            ApiResponse(responseCode = "403", description = FORBIDDEN_RESPONSE_DESCRIPTION),
            ApiResponse(responseCode = "404", description = STREAM_NOT_FOUND_RESPONSE_DESCRIPTION),
            ApiResponse(responseCode = "413", description = BODY_TOO_LARGE_RESPONSE_DESCRIPTION),
            ApiResponse(
                responseCode = "429",
                description = "- `ssf.verification.too_early`: a verification event was accepted for this stream " +
                    "less than `min_verification_interval` seconds ago. The `Retry-After` header gives the number " +
                    "of seconds left.",
                headers = [
                    Header(
                        name = RETRY_AFTER,
                        description = RETRY_AFTER_HEADER_DESCRIPTION,
                        schema = Schema(type = "integer")
                    )
                ]
            )
        ]
    )
    @Post(VERIFY_PATH)
    @Status(NO_CONTENT)
    suspend fun requestVerification(
        authentication: Authentication,
        @Body resource: StreamVerificationInputResource
    ) {
        checkTransmitting()
        val stream = findStream(authentication, resource.streamId)
        val result = streamManager.requestVerification(stream, resource.state)
        if (result is VerificationRequestResult.TooEarly) {
            throw VerificationTooEarlyException(result.retryAfterSeconds)
        }
    }

    /**
     * Refuse with `404` where this server transmits no stream, as it would answer were the routes not served.
     */
    private suspend fun checkTransmitting() {
        if (!streamManager.isTransmitting()) throw httpExceptionOf(NOT_FOUND, "not_found", "description.not_found")
    }

    /**
     * Refuse a change to a stream with `403`, once this server is known to transmit any.
     */
    private suspend fun refuseChange(): Nothing {
        checkTransmitting()
        throw httpExceptionOf(FORBIDDEN, "ssf.stream.read_only", "description.ssf.stream.read_only")
    }

    /**
     * The stream of the client [authentication] names, which [streamId] has to name: `400` where it names none, and
     * `404` where the client has no stream or [streamId] names another client's.
     */
    private fun findStream(authentication: Authentication, streamId: String?): SharedSignalsStream {
        if (streamId == null) {
            throw recoverableHttpExceptionOf(BAD_REQUEST, "ssf.stream_id.missing", "description.ssf.stream_id.missing")
        }
        return streamManager.findStreamOrNull(authentication.clientAuthentication.client).named(streamId)
    }

    /**
     * This stream, where [streamId] is its identifier, refused with `404` otherwise: a client is told nothing of
     * another client's stream, not even that it exists.
     */
    private fun SharedSignalsStream?.named(streamId: String): SharedSignalsStream =
        this?.takeIf { it.id == streamId }.orNotFound()

    /**
     * The refusal of a verification event asked for within the stream's interval, with a `Retry-After` saying in how
     * many seconds the next one is accepted.
     */
    private class VerificationTooEarlyException(
        private val retryAfterSeconds: Long
    ) : LocalizedHttpException(
        status = TOO_MANY_REQUESTS,
        recoverable = true,
        detailsId = "ssf.verification.too_early",
        descriptionId = "description.ssf.verification.too_early",
        values = mapOf("interval" to SharedSignalsStreamManager.MIN_VERIFICATION_INTERVAL.seconds.toString())
    ) {
        override val headers: Map<String, String> get() = mapOf(RETRY_AFTER to retryAfterSeconds.toString())
    }

    companion object {
        const val STREAM_PATH = "/stream"
        const val STATUS_PATH = "/status"
        const val VERIFY_PATH = "/verify"

        const val SSF_STREAM_ENDPOINT = "$SSF_SURFACE$STREAM_PATH"
        const val SSF_STATUS_ENDPOINT = "$SSF_SURFACE$STATUS_PATH"
        const val SSF_VERIFY_ENDPOINT = "$SSF_SURFACE$VERIFY_PATH"

        private const val ENABLED = "enabled"

        private const val STREAM_ID_PARAMETER_DESCRIPTION = "Identifier of the stream, which is this client's " +
            "identifier."
        private const val FORBIDDEN_RESPONSE_DESCRIPTION =
            "- `forbidden`: the access token does not carry the scope `ssf:stream:read`."
        private const val READ_ONLY_RESPONSE_DESCRIPTION =
            "- `ssf.stream.read_only`: a stream cannot be changed through this API."
        private const val NOT_TRANSMITTING_RESPONSE_DESCRIPTION =
            "- `not_found`: no client of this server has a stream."
        private const val STREAM_NOT_FOUND_RESPONSE_DESCRIPTION = NOT_TRANSMITTING_RESPONSE_DESCRIPTION +
            "\n- `not_found`: this client has no stream, or `stream_id` names another client's."
        private const val STREAM_ID_MISSING_RESPONSE_DESCRIPTION =
            "- `ssf.stream_id.missing`: `stream_id` is not sent."
    }
}

/**
 * The list of streams the configuration read answers without a `stream_id`, named only so that the published document
 * describes it: the handler answers a plain list.
 */
@ArraySchema(schema = Schema(implementation = StreamConfigurationResource::class))
private abstract class StreamConfigurationListSchema : List<StreamConfigurationResource>
