package com.watermelon.app.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.watermelon.data.remote.payments.BackendCreateOrderRequest
import com.watermelon.data.remote.payments.BackendVerifyPaymentRequest
import com.watermelon.data.remote.payments.PaymentApi
import com.watermelon.domain.repository.AuthRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import javax.inject.Inject

enum class StudentVerificationStatus { IDLE, PENDING, APPROVED }

@HiltViewModel
class PremiumViewModel @Inject constructor(
    private val authRepository: AuthRepository,
    private val paymentApi: PaymentApi
) : ViewModel() {

    private val _isPremium = MutableStateFlow(false)
    val isPremium: StateFlow<Boolean> = _isPremium.asStateFlow()

    private val _planExpiresAt = MutableStateFlow<String?>(null)
    val planExpiresAt: StateFlow<String?> = _planExpiresAt.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _pendingOrderId = MutableStateFlow<String?>(null)
    val pendingOrderId: StateFlow<String?> = _pendingOrderId.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _studentStatus = MutableStateFlow(StudentVerificationStatus.IDLE)
    val studentStatus: StateFlow<StudentVerificationStatus> = _studentStatus.asStateFlow()

    private var _pendingPlan: String = ""
    val pendingPlan: String get() = _pendingPlan

    init {
        viewModelScope.launch {
            authRepository.getCurrentUser().collect { user ->
                _isPremium.value = user?.plan != null && user.plan != com.watermelon.domain.model.SubscriptionPlan.FREE
                _planExpiresAt.value = user?.planExpiresAt
            }
        }
    }

    fun createOrder(plan: String, amount: Int, onOrderCreated: (String) -> Unit) {
        _pendingPlan = plan
        viewModelScope.launch(Dispatchers.IO) {
            _isLoading.value = true
            try {
                val userId = authRepository.getCurrentUserId() ?: "anonymous"
                val email = authRepository.getCurrentUserEmail() ?: "user@watermelon.com"
                
                val request = BackendCreateOrderRequest(
                    userId = userId,
                    email = email,
                    phone = "98" + (10000000..99999999).random().toString(),
                    name = "User",
                    amount = amount,
                    plan = plan
                )

                val response = paymentApi.createOrder(request)
                
                Timber.d("Backend API: Order Response Received: $response")
                
                if (response.success && response.paymentLink != null && response.orderId != null) {
                    Timber.d("Backend API: Successfully created order: ${response.orderId}")
                    _pendingOrderId.value = response.orderId
                    withContext(Dispatchers.Main) {
                        onOrderCreated(response.paymentLink!!)
                    }
                } else {
                    Timber.e("Backend API: Failed to get valid order details. message=${response.message}")
                    _error.value = response.message ?: "Unable to start payment. Please try again."
                }
            } catch (e: Exception) {
                val errorMsg = e.message ?: "Unknown error"
                Timber.e(e, "Backend API Create order failed: $errorMsg")
                _error.value = "Payment service unavailable. Check your connection and try again. ($errorMsg)"
            } finally {
                _isLoading.value = false
            }
        }
    }

    fun verifyPayment(orderId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            _isLoading.value = true
            try {
                val userId = authRepository.getCurrentUserId() ?: return@launch
                val planName = when (_pendingPlan) {
                    "yearly" -> "PREMIUM_INDIVIDUAL"
                    else -> "PREMIUM_INDIVIDUAL"
                }
                
                val response = paymentApi.verifyPayment(
                    BackendVerifyPaymentRequest(
                        orderId = orderId,
                        userId = userId,
                        plan = planName
                    )
                )
                
                if (response.success) {
                    // Refresh the user profile from Supabase to grab the new plan and expiry date
                    authRepository.refreshUser()
                    _isPremium.value = true
                    _error.value = null
                    _pendingOrderId.value = null
                } else {
                    _error.value = "We couldn't confirm your payment. Message: ${response.message}"
                }
            } catch (e: Exception) {
                Timber.e(e, "Payment verification failed")
                _error.value = "Payment verification failed. Please try again."
            } finally {
                _isLoading.value = false
            }
        }
    }

    fun onPaymentError(code: Int, message: String) {
        _error.value = "Payment was cancelled or declined. Please try again."
    }

    fun submitStudentVerification(email: String) {
        viewModelScope.launch {
            _studentStatus.value = StudentVerificationStatus.PENDING
            _error.value = null
            Timber.d("Student verification submitted: $email")
        }
    }

    fun clearError() {
        _error.value = null
    }
}
