package com.myappvpn.config

/** Values intentionally centralized here so the owner can replace the placeholders without hunting through UI code. */
object AppConfig {
    const val SUBSCRIPTION_URL =
        "https://gitverse.ru/api/repos/Bayram/Mifasub/raw/branch/master/sub.txt"

    // Replace with the actual public key after generating the administrator key pair.
    const val ACTIVATION_PUBLIC_KEY_BASE64 = "REPLACE_WITH_PUBLIC_KEY_BASE64"

    object Contacts {
        const val TELEGRAM = "https://t.me/your_username"
        const val WHATSAPP = "https://wa.me/00000000000"
        const val IMO = "https://imo.im/"
        const val EMAIL = "developer@example.com"
    }
}
