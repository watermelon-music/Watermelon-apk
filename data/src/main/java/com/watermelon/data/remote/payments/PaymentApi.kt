package com.watermelon.data.remote.payments

import retrofit2.http.Body
import retrofit2.http.POST

interface PaymentApi {

    // Relative to the configured WATERMELON_API_URL (Retrofit base URL).
    @POST("payments/create-order")
    suspend fun createOrder(
        @Body request: BackendCreateOrderRequest
    ): BackendCreateOrderResponse

    @POST("payments/verify-payment")
    suspend fun verifyPayment(
        @Body request: BackendVerifyPaymentRequest
    ): BackendVerifyPaymentResponse
}

data class BackendCreateOrderRequest(
    val userId: String,
    val email: String,
    val phone: String,
    val name: String,
    val amount: Int,
    val plan: String
)

data class BackendCreateOrderResponse(
    val success: Boolean,
    val orderId: String?,
    val paymentSessionId: String?,
    val paymentLink: String?,
    val message: String?
)

data class BackendVerifyPaymentRequest(
    val orderId: String,
    val userId: String,
    val plan: String
)

data class BackendVerifyPaymentResponse(
    val success: Boolean,
    val message: String?
)
