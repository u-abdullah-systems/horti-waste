package com.example.data.model

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "incinerator_records",
    indices = [
        Index(value = ["dateString"]),
        Index(value = ["timestamp"])
    ]
)
data class IncineratorRecord(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val dateString: String, // "yyyy-MM-dd"
    val timestamp: Long = System.currentTimeMillis(),
    val plasticKg: Double = 0.0,
    val paperKg: Double = 0.0,
    val organicKg: Double = 0.0,
    val landfillKg: Double = 0.0,
    val combustibleKg: Double = 0.0,
    val notes: String = ""
) {
    val totalKg: Double
        get() = plasticKg + paperKg + organicKg + landfillKg + combustibleKg
}

data class DailyIncineratorSummary(
    val dateString: String,
    val totalPlasticKg: Double,
    val totalPaperKg: Double,
    val totalOrganicKg: Double,
    val totalLandfillKg: Double,
    val totalCombustibleKg: Double,
    val totalBatchCount: Int
) {
    val totalKg: Double
        get() = totalPlasticKg + totalPaperKg + totalOrganicKg + totalLandfillKg + totalCombustibleKg
}

