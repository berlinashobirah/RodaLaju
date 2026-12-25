package com.rodalaju.rental.data

import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.tasks.await
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** Satu pesanan berbayar untuk laporan finansial (dibaca dari bookings/{id}). */
data class ReportBooking(
    val carId: Int,
    val carName: String,
    /** Tanggal pesanan dibuat (WIB); dipakai untuk menentukan periode, sama seperti grafik di Dashboard. */
    val date: LocalDate,
    val days: Int,
    val rent: Long,
    val outOfTownFee: Long,
    val driverFee: Long,
    val deliveryFee: Long,
    val discount: Long,
    val total: Long,
    /** Denda & biaya tambahan saat pengembalian (bookings/{id}.penaltyTotal). */
    val penalty: Long
)

/** Periode laporan, tanggal awal dan akhir sama-sama termasuk. */
data class ReportPeriod(val start: LocalDate, val end: LocalDate, val label: String) {
    val days: Int get() = (ChronoUnit.DAYS.between(start, end) + 1).toInt().coerceAtLeast(1)

    /** Periode dengan panjang sama tepat sebelum periode ini (untuk pembanding). */
    fun previous(): ReportPeriod {
        val prevEnd = start.minusDays(1)
        return ReportPeriod(prevEnd.minusDays(days - 1L), prevEnd, label)
    }
}

data class FleetRank(
    val carId: Int,
    val name: String,
    val daysRented: Int,
    val revenue: Long,
    /** 0..100, hari tersewa dibanding panjang periode (dibatasi 100). */
    val utilization: Int
)

data class FinancialReport(
    val period: ReportPeriod,
    /** Omzet kotor = sewa + driver + antar - diskon + denda. */
    val gross: Long,
    val previousGross: Long,
    /** Perubahan dibanding periode sebelumnya (persen); null bila periode sebelumnya 0. */
    val changePercent: Double?,
    val dailyAverage: Long,
    val rental: Long,
    val driver: Long,
    val driverTrips: Int,
    val penalties: Long,
    val penaltyCount: Int,
    val delivery: Long,
    val deliveryCount: Int,
    val discount: Long,
    val orders: Int,
    val topFleet: List<FleetRank>
) {
    fun share(part: Long): Double = if (gross > 0) part * 100.0 / gross else 0.0
}

object ReportRepository {

    private val WIB: ZoneId = ZoneId.of("Asia/Jakarta")
    private val PAID = listOf("confirmed", "ongoing", "penalty_due", "completed")

    /** Semua pesanan yang sudah dibayar (confirmed / ongoing / penalty_due / completed). Hanya admin yang boleh membaca. */
    suspend fun load(): List<ReportBooking> {
        val docs = FirebaseFirestore.getInstance().collection("bookings")
            .whereIn("status", PAID).get().await().documents
        return docs.mapNotNull { d ->
            val created = d.getTimestamp("createdAt")?.toDate()?.time ?: return@mapNotNull null
            val carId = d.getLong("carId")?.toInt() ?: return@mapNotNull null
            ReportBooking(
                carId = carId,
                carName = d.getString("carName").orEmpty(),
                date = Instant.ofEpochMilli(created).atZone(WIB).toLocalDate(),
                days = d.getLong("days")?.toInt() ?: 1,
                rent = d.getLong("rent") ?: 0L,
                outOfTownFee = d.getLong("outOfTownFee") ?: 0L,
                driverFee = d.getLong("driverFee") ?: 0L,
                deliveryFee = d.getLong("deliveryFee") ?: 0L,
                discount = d.getLong("discount") ?: 0L,
                total = d.getLong("total") ?: 0L,
                penalty = d.getLong("penaltyTotal") ?: 0L
            )
        }
    }

    fun today(): LocalDate = LocalDate.now(WIB)
}

object ReportCalculator {

    private fun within(b: ReportBooking, p: ReportPeriod) = !b.date.isBefore(p.start) && !b.date.isAfter(p.end)

    private fun gross(list: List<ReportBooking>) = list.sumOf { it.total + it.penalty }

    fun build(all: List<ReportBooking>, period: ReportPeriod, topN: Int = 3): FinancialReport {
        val items = all.filter { within(it, period) }
        val prevGross = gross(all.filter { within(it, period.previous()) })
        val gross = gross(items)
        val change = if (prevGross > 0) (gross - prevGross) * 100.0 / prevGross else null

        // Rata-rata harian dihitung sampai hari ini bila periode belum berakhir.
        val elapsed = (ChronoUnit.DAYS.between(period.start, minOf(period.end, ReportRepository.today())) + 1)
            .toInt().coerceAtLeast(1)

        val fleet = items.groupBy { it.carId }.map { (carId, list) ->
            val days = list.sumOf { it.days }
            FleetRank(
                carId = carId,
                name = list.first().carName,
                daysRented = days,
                revenue = list.sumOf { it.total },
                utilization = (days * 100 / period.days).coerceIn(0, 100)
            )
        }.sortedWith(compareByDescending<FleetRank> { it.daysRented }.thenByDescending { it.revenue }).take(topN)

        return FinancialReport(
            period = period,
            gross = gross,
            previousGross = prevGross,
            changePercent = change,
            dailyAverage = gross / elapsed,
            rental = items.sumOf { it.rent + it.outOfTownFee },
            driver = items.sumOf { it.driverFee },
            driverTrips = items.count { it.driverFee > 0 },
            penalties = items.sumOf { it.penalty },
            penaltyCount = items.count { it.penalty > 0 },
            delivery = items.sumOf { it.deliveryFee },
            deliveryCount = items.count { it.deliveryFee > 0 },
            discount = items.sumOf { it.discount },
            orders = items.size,
            topFleet = fleet
        )
    }
}
