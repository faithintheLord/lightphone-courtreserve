package io.github.faithinthelord.courts.portal

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class ConsolidatedSlotDto(
    val Start: String? = null,
    val End: String? = null,
    @SerialName("CourtType") val courtType: String? = null,
    @SerialName("CourtTypeId") val courtTypeId: Int? = null,
    @SerialName("AvailableCourtIds") val availableCourtIds: List<Int> = emptyList(),
    @SerialName("AvailableCourts") val availableCourts: Int = 0,
    @SerialName("IsClosed") val isClosed: Boolean = false,
    @SerialName("IsInPast") val isInPast: Boolean = false,
)

fun ConsolidatedSlotDto.toOpenSlotOrNull(): OpenSlot? {
    if (!isBookable()) return null
    val start = parseMsDate(Start) ?: return null
    val end = parseMsDate(End) ?: return null
    val type = courtType?.trim().orEmpty().ifEmpty { "Court" }
    val typeId = courtTypeId ?: return null
    if (availableCourtIds.isEmpty()) return null
    return OpenSlot(
        start = start,
        end = end,
        courtType = type,
        courtTypeId = typeId,
        availableCourtIds = availableCourtIds,
    )
}

fun ConsolidatedSlotDto.isBookable(): Boolean =
    availableCourts > 0 && !isClosed && !isInPast

fun filterOpenSlots(dtos: List<ConsolidatedSlotDto>): List<OpenSlot> =
    dtos.mapNotNull { it.toOpenSlotOrNull() }