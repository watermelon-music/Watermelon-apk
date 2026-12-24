package com.watermelon.app.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.watermelon.data.remote.payments.BackendCreateOrderRequest
import com.watermelon.data.remote.payments.BackendPlan
import com.watermelon.data.remote.payments.BackendVerifyPaymentRequest
import com.watermelon.data.remote.payments.PaymentApi
import com.watermelon.data.remote.payments.serverMessage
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

@HiltViewModel
class PremiumViewModel @Inject constructor(
    private val authRepository: AuthRepository,
    private val paymentApi: PaymentApi,
    @dagger.hilt.android.qualifiers.ApplicationContext appContext: android.content.Context
) : ViewModel() {

    private val _isPremium = MutableStateFlow(false)
    val isPremium: StateFlow<Boolean> = _isPremium.asStateFlow()

    /** Known only once the account is loaded, so the plans don't flash up for a Premium user. */
    private val _isReady = MutableStateFlow(false)
    val isReady: StateFlow<Boolean> = _isReady.asStateFlow()

    /** Null while loading; a failure can be tried again with [loadPlans]. */
    private val _plans = MutableStateFlow<Result<List<BackendPlan>>?>(null)
    val plans: StateFlow<Result<List<BackendPlan>>?> = _plans.asStateFlow()

    fun loadPlans() {
        if (_plans.value?.isSuccess == true) return
        _plans.value = null
        viewModelScope.launch {
            _plans.value = try {
                Result.success(paymentApi.plans().plans.orEmpty().sortedByDescending { it.days }.also { check(it.isNotEmpty()) })
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w(e, "Prices")
                Result.failure(e)
            }
        }
    }

    private val _planExpiresAt = MutableStateFlow<String?>(null)
    val planExpiresAt: StateFlow<String?> = _planExpiresAt.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _pendingOrderId = MutableStateFlow<String?>(null)
    val pendingOrderId: StateFlow<String?> = _pendingOrderId.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    /** An order the user may have paid: kept until it's settled, even if the app is closed meanwhile. */
    private val prefs = appContext.getSharedPreferences("pending_payment", android.content.Context.MODE_PRIVATE)

    private fun setPendingOrder(orderId: String?, userId: String?) {
        prefs.edit().apply { if (orderId == null) clear() else putString("order", orderId).putString("user", userId) }.apply()
        _pendingOrderId.value = orderId
    }

    init {
        viewModelScope.launch {
            authRepository.getCurrentUser().collect { user ->
                _isPremium.value = user?.plan != null && user.plan != com.watermelon.domain.model.SubscriptionPlan.FREE
                _planExpiresAt.value = user?.planExpiresAt
                _isReady.value = true
                // Only for the account that made the order.
                if (user != null) _pendingOrderId.value = prefs.getString("order", null).takeIf { prefs.getString("user", null) == user.id }
            }
        }
    }

    fun createOrder(plan: String, onOrderCreated: (String) -> Unit) {
        if (_isLoading.value) return
        viewModelScope.launch(Dispatchers.IO) {
            _isLoading.value = true
            _error.value = null
            try {
                val userId = authRepository.getCurrentUserId()
                val token = authRepository.getCurrentAccessToken()
                if (userId == null || token == null) {
                    _error.value = "Sign in again to buy Premium."
                    return@launch
                }
                val response = paymentApi.createOrder("Bearer $token", BackendCreateOrderRequest(plan))
                
                if (response.success && response.paymentLink != null && response.orderId != null) {
                    Timber.d("Backend API: Successfully created order: ${response.orderId}")
                    setPendingOrder(response.orderId, userId)
                    withContext(Dispatchers.Main) {
                        onOrderCreated(response.paymentLink!!)
                    }
                } else {
                    Timber.e("Backend API: Failed to get valid order details. message=${response.message}")
                    _error.value = response.message ?: "Unable to start payment. Please try again."
                }
            } catch (e: Exception) {
                Timber.e(e, "Backend API Create order failed")
                _error.value = e.serverMessage() ?: "Payment service unavailable. Check your connection and try again. Nothing was charged."
            } finally {
                _isLoading.value = false
            }
        }
    }

    /** The user says they didn't pay: the plans can be chosen again. */
    fun forgetOrder() {
        setPendingOrder(null, null)
        _error.value = null
    }

    /** [quiet]: just looking, e.g. when coming back from the payment page; "not paid yet" isn't an error then. */
    fun verifyPayment(orderId: String, quiet: Boolean = false) {
        if (_isLoading.value) return
        viewModelScope.launch(Dispatchers.IO) {
            _isLoading.value = true
            try {
                val token = authRepository.getCurrentAccessToken()
                if (token == null) {
                    _error.value = "Sign in again, then check your payment here."
                    return@launch
                }
                val response = paymentApi.verifyPayment("Bearer $token", BackendVerifyPaymentRequest(orderId))
                
                if (response.success) {
                    // Refresh the user profile from Supabase to grab the new plan and expiry date
                    authRepository.refreshUser()
                    _isPremium.value = true
                    _error.value = null
                    setPendingOrder(null, null)
                } else {
                    if (!quiet) _error.value = response.message ?: "Your payment isn't confirmed yet. Try again in a minute."
                }
            } catch (e: Exception) {
                Timber.e(e, "Payment verification failed")
                val why = e.serverMessage()
                if (!quiet) _error.value = why?.let { "Your payment isn't confirmed yet. $it" } ?: "Couldn't check the payment. Try again in a minute."
            } finally {
                _isLoading.value = false
            }
        }
    }

    fun onPaymentError(code: Int, message: String) {
        _error.value = "Payment was cancelled or declined. Please try again."
    }

    fun clearError() {
        _error.value = null
    }
}
