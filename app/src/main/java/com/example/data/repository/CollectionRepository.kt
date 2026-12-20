package com.example.data.repository

import com.example.data.local.CollectionDao
import com.example.data.local.IncineratorDao
import com.example.data.model.CollectionRecord
import com.example.data.model.ColonyOverview
import com.example.data.model.DailyIncineratorSummary
import com.example.data.model.DailySummary
import com.example.data.model.HouseTypeStat
import com.example.data.model.IncineratorRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import java.util.Locale

class CollectionRepository(
    private val dao: CollectionDao,
    private val incineratorDao: IncineratorDao? = null
) {

    val allDates: Flow<List<String>> = dao.getAllDates().distinctUntilChanged()

    fun getRecordsForDate(date: String): Flow<List<CollectionRecord>> {
        return dao.getRecordsForDate(date).distinctUntilChanged()
    }

    fun getHouseHistory(houseType: String, houseNumber: String): Flow<List<CollectionRecord>> {
        return dao.getHistoryForHouse(houseType.trim().uppercase(Locale.US), houseNumber.trim()).distinctUntilChanged()
    }

    fun searchRecords(query: String): Flow<List<CollectionRecord>> {
        return dao.searchRecords(query.trim()).distinctUntilChanged()
    }

    suspend fun findExistingRecordToday(houseType: String, houseNumber: String, date: String): CollectionRecord? {
        return dao.getRecordForHouseOnDate(houseType.trim().uppercase(), houseNumber.trim(), date)
    }

    suspend fun saveRecord(
        houseType: String,
        houseNumber: String,
        isSegregated: Boolean,
        dateString: String,
        notes: String = ""
    ): CollectionRecord {
        val cleanType = houseType.trim().uppercase()
        val cleanNumber = houseNumber.trim()
        val existing = dao.getRecordForHouseOnDate(cleanType, cleanNumber, dateString)

        val recordToSave = if (existing != null) {
            existing.copy(
                isSegregated = isSegregated,
                timestamp = System.currentTimeMillis(),
                notes = notes
            )
        } else {
            CollectionRecord(
                houseType = cleanType,
                houseNumber = cleanNumber,
                isSegregated = isSegregated,
                timestamp = System.currentTimeMillis(),
                dateString = dateString,
                notes = notes
            )
        }

        if (existing != null) {
            dao.updateRecord(recordToSave)
            return recordToSave
        } else {
            val newId = dao.insertRecord(recordToSave)
            return recordToSave.copy(id = newId)
        }
    }

    suspend fun toggleSegregation(record: CollectionRecord) {
        val updated = record.copy(
            isSegregated = !record.isSegregated,
            timestamp = System.currentTimeMillis()
        )
        dao.updateRecord(updated)
    }

    suspend fun deleteRecord(record: CollectionRecord) {
        dao.deleteRecord(record)
    }

    suspend fun deleteRecordById(id: Long) {
        dao.deleteRecordById(id)
    }

    fun getDailySummaryFlow(date: String): Flow<DailySummary> {
        return dao.getRecordsForDate(date)
            .map { list ->
                val total = list.size
                var segregated = 0
                for (r in list) {
                    if (r.isSegregated) segregated++
                }
                DailySummary(
                    dateString = date,
                    totalHouses = total,
                    segregatedCount = segregated,
                    mixedCount = total - segregated
                )
            }
            .distinctUntilChanged()
            .flowOn(Dispatchers.Default)
    }

    fun getAllDailySummaries(): Flow<List<DailySummary>> {
        return dao.getAllRecords()
            .map { list ->
                list.groupBy { it.dateString }
                    .map { (date, records) ->
                        val total = records.size
                        var segregated = 0
                        for (r in records) {
                            if (r.isSegregated) segregated++
                        }
                        DailySummary(
                            dateString = date,
                            totalHouses = total,
                            segregatedCount = segregated,
                            mixedCount = total - segregated
                        )
                    }
                    .sortedBy { it.dateString }
            }
            .distinctUntilChanged()
            .flowOn(Dispatchers.Default)
    }

    fun getColonyOverviewFlow(date: String): Flow<ColonyOverview> {
        val supportedTypes = listOf("B", "C", "D", "E", "F", "G", "H")
        return dao.getRecordsForDate(date)
            .map { list ->
                val total = list.size
                var segregated = 0
                val grouped = HashMap<String, MutableList<CollectionRecord>>(8)
                for (r in list) {
                    if (r.isSegregated) segregated++
                    val key = r.houseType.uppercase(Locale.US)
                    grouped.getOrPut(key) { ArrayList() }.add(r)
                }

                val typeStats = supportedTypes.map { type ->
                    val typeRecords = grouped[type]
                    val typeTotal = typeRecords?.size ?: 0
                    var typeSegregated = 0
                    if (typeRecords != null) {
                        for (r in typeRecords) {
                            if (r.isSegregated) typeSegregated++
                        }
                    }
                    HouseTypeStat(
                        houseType = type,
                        totalHouses = typeTotal,
                        segregatedCount = typeSegregated,
                        mixedCount = typeTotal - typeSegregated
                    )
                }

                ColonyOverview(
                    dateString = date,
                    totalHouses = total,
                    segregatedCount = segregated,
                    mixedCount = total - segregated,
                    typeStats = typeStats,
                    records = list
                )
            }
            .distinctUntilChanged()
            .flowOn(Dispatchers.Default)
    }

    suspend fun clearAllRecords() {
        dao.deleteAllRecords()
        incineratorDao?.deleteAllRecords()
    }

    suspend fun seedInitialDataIfEmpty(todayDate: String) {
        // Sample data seeding removed per user request. App starts with clean empty state.
    }

    // Incinerator Operations
    fun getIncineratorRecordsForDate(date: String): Flow<List<IncineratorRecord>> {
        return incineratorDao?.getRecordsForDate(date) ?: flowOf(emptyList())
    }

    fun getAllIncineratorRecords(): Flow<List<IncineratorRecord>> {
        return incineratorDao?.getAllRecords() ?: flowOf(emptyList())
    }

    suspend fun saveIncineratorRecord(
        plasticKg: Double,
        paperKg: Double,
        organicKg: Double,
        landfillKg: Double = 0.0,
        combustibleKg: Double = 0.0,
        dateString: String,
        notes: String = ""
    ): IncineratorRecord? {
        if (incineratorDao == null) return null
        val record = IncineratorRecord(
            dateString = dateString,
            timestamp = System.currentTimeMillis(),
            plasticKg = plasticKg,
            paperKg = paperKg,
            organicKg = organicKg,
            landfillKg = landfillKg,
            combustibleKg = combustibleKg,
            notes = notes
        )
        val id = incineratorDao.insertRecord(record)
        return record.copy(id = id)
    }

    suspend fun deleteIncineratorRecord(record: IncineratorRecord) {
        incineratorDao?.deleteRecord(record)
    }

    fun getDailyIncineratorSummaryFlow(date: String): Flow<DailyIncineratorSummary> {
        return getIncineratorRecordsForDate(date).map { list ->
            val totalPlastic = list.sumOf { it.plasticKg }
            val totalPaper = list.sumOf { it.paperKg }
            val totalOrganic = list.sumOf { it.organicKg }
            val totalLandfill = list.sumOf { it.landfillKg }
            val totalCombustible = list.sumOf { it.combustibleKg }
            DailyIncineratorSummary(
                dateString = date,
                totalPlasticKg = totalPlastic,
                totalPaperKg = totalPaper,
                totalOrganicKg = totalOrganic,
                totalLandfillKg = totalLandfill,
                totalCombustibleKg = totalCombustible,
                totalBatchCount = list.size
            )
        }
    }
}
