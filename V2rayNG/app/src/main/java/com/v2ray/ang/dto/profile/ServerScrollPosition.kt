package com.v2ray.ang.dto.profile

/** The last unfiltered viewport, independent of the selected server and the current search. */
data class ServerScrollPosition(val index: Int, val offset: Int, val guid: String?)

internal data class ServerScrollPositions(
    val lists: Map<String, ServerScrollPosition> = emptyMap(),
    val grids: Map<String, ServerScrollPosition> = emptyMap()
) {
    companion object {
        val Empty = ServerScrollPositions()
    }
}
