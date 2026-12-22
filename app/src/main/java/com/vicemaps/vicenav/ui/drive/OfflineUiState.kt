package com.vicemaps.vicenav.ui.drive

import com.vicemaps.vicenav.offline.OfflineCacheInfo
import com.vicemaps.vicenav.offline.OfflineRegion

/** State of the offline maps download screen. */
data class OfflineUiState(
    val radiusKm: Float = 3f,
    val downloading: Boolean = false,
    val downloadedTiles: Int = 0,
    val totalTiles: Int = 0,
    val error: String? = null,
    val regions: List<OfflineRegion> = emptyList(),
    /** Disk usage of the map, `null` until measured. */
    val cache: OfflineCacheInfo? = null,
    /** True while "SVUOTA CACHE" is running. */
    val clearingCache: Boolean = false,
)
