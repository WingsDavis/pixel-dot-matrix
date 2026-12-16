package com.example.service

enum class VpnState { STOPPED, STARTING, ACTIVE, FAILED, REVOKED }

data class VpnStatus(val state: VpnState, val message: String)

internal const val DNS_ONLY_LIMITS =
    "UDP DNS to 10.0.0.1 only. Not a full-device VPN; no DNS-over-HTTPS, DNS-over-TLS, or DNS-over-TCP filtering."
