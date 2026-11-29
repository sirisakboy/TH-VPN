package com.arenavpn.android.data

/** Exact spelling from the user's three TrueID supported-link screenshots. Not a carrier whitelist. */
object CarrierHostCatalog {
    val trueIdScreenshotHosts = listOf(
        "amaze.trueid.net", "news.trueid.net", "mychannel.trueid.net", "explore.trueid.net",
        "food.trueid.net", "ttid.co", "trueid.net", "byteplus.trueid.net", "privilege.trueid.net",
        "sport.trueid.net", "truecloud.trueid.net", "women.trueid.net", "entertainment.trueid.net",
        "www.trueid.net", "myservices.trueid.net", "shopping.trueid.net", "commerce.trueid.net",
        "mytrueid.trueid.net", "travel.trueid.net", "live.trueid.net", "blacknut.trueid.net",
        "tv.trueid.net", "mylibrary.trueid.net", "creators.trueid.net", "thevoice.trueid.net",
        "community.trueid.net", "miniapp.trueid.net", "trueid.onelink.me", "tatang.trueid.net"
    )

    fun hosts(tweakId: String): List<String> = when (tweakId) {
        "true-id", "true-nopro", "true-64k" -> listOf("www.trueid.net") + trueIdScreenshotHosts
        "true-whatsapp" -> listOf("www.whatsapp.com", "whatsapp.com", "web.whatsapp.com")
        "true-twitter" -> listOf("www.twitter.com", "twitter.com", "abs.twimg.com")
        else -> emptyList()
    }.distinct() // Deliberately never remove/add www or normalize one hostname into another.
}
