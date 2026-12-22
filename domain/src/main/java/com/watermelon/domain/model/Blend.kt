package com.watermelon.domain.model

/** One song in a person's shared Blend taste; [weight] is how strongly they like it. */
data class BlendTasteSong(
    val songId: String,
    val title: String,
    val artist: String,
    val coverUrl: String?,
    val audioUrl: String?,
    val weight: Int
)

/** A Blend as seen by the signed-in user: who it's with and when their copy was last rebuilt. */
data class BlendInfo(
    val blendId: String,
    val playlistId: String?,
    val myName: String,
    val myAvatarUrl: String?,
    val partnerId: String,
    val partnerName: String,
    val partnerAvatarUrl: String?,
    val lastRefreshedAt: Long?,
    /** False until the friend has shared their taste; the mix is then only partly theirs. */
    val includesPartner: Boolean
) {
    companion object {
        const val REFRESH_DAYS = 7
    }
}
