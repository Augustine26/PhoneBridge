package com.phonebridge

import org.json.JSONObject

/** Shared handle so services can push events to the connected PC. */
object Bridge {
    @Volatile var server: BridgeServer? = null
    fun broadcast(o: JSONObject) { server?.sendAll(o.toString()) }
}
