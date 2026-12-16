package app.enduring

import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody

internal fun Request.testResponse(
    code: Int,
    message: String = "Fixture",
    body: String = "",
): Response.Builder = Response.Builder()
    .request(this)
    .protocol(Protocol.HTTP_1_1)
    .code(code)
    .message(message)
    .body(body.toResponseBody())
