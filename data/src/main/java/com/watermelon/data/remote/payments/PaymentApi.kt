package com.watermelon.data.remote.payments

import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST

interface PaymentApi {

    /** What can be bought, with today's prices. */
    @GET("payments/plans")
    suspend fun plans(): BackendPlansResponse

    // Relative to the configured WATERMELON_API_URL (Retrofit base URL).
    @POST("payments/create-order")
    suspend fun createOrder(
        @Header("Authorization") bearer: String,
        @Body request: BackendCreateOrderRequest
    ): BackendCreateOrderResponse

    @POST("payments/verify-payment")
    suspend fun verifyPayment(
        @Header("Authorization") bearer: String,
        @Body request: BackendVerifyPaymentRequest
    ): BackendVerifyPaymentResponse
}

data class BackendPlansResponse(val plans: List<BackendPlan>?)

/** [amount] in rupees. */
data class BackendPlan(val id: String, val amount: Int, val days: Int)

/** The server takes the user from the login and the price from its own list. */
data class BackendCreateOrderRequest(val plan: String)

data class BackendCreateOrderResponse(
    val success: Boolean,
    val orderId: String?,
    val paymentSessionId: String?,
    val paymentLink: String?,
    val message: String?
)

data class BackendVerifyPaymentRequest(val orderId: String)

data class BackendVerifyPaymentResponse(
    val success: Boolean,
    val message: String?
)

/** The server's own words for a refusal, e.g. "You already have Premium."; null for anything else. */
fun Throwable.serverMessage(): String? {
    val body = (this as? retrofit2.HttpException)?.response()?.errorBody()?.string() ?: return null
    return runCatching { org.json.JSONObject(body).getString("message") }.getOrNull()
}
