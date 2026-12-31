package com.example.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import com.example.astronomy.Mat3
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "lens_calibrations")
data class CalibrationEntity(
    @PrimaryKey val lensId: String,
    val lensLabel: String,
    val focalLengthPx: Double,
    val k1: Double,
    val m00: Double,
    val m01: Double,
    val m02: Double,
    val m10: Double,
    val m11: Double,
    val m12: Double,
    val m20: Double,
    val m21: Double,
    val m22: Double,
    val residualDeg: Double,
    val shotsUsed: Int,
    val knownLat: Double,
    val knownLon: Double,
    val updatedAtMillis: Long
) {
    fun toBoresightMatrix(): Mat3 = Mat3(
        doubleArrayOf(m00, m01, m02, m10, m11, m12, m20, m21, m22)
    )

    companion object {
        fun fromMatrix(
            lensId: String,
            lensLabel: String,
            focalLengthPx: Double,
            k1: Double,
            matrix: Mat3,
            residualDeg: Double,
            shotsUsed: Int,
            knownLat: Double,
            knownLon: Double,
            updatedAtMillis: Long
        ): CalibrationEntity = CalibrationEntity(
            lensId = lensId,
            lensLabel = lensLabel,
            focalLengthPx = focalLengthPx,
            k1 = k1,
            m00 = matrix.m[0], m01 = matrix.m[1], m02 = matrix.m[2],
            m10 = matrix.m[3], m11 = matrix.m[4], m12 = matrix.m[5],
            m20 = matrix.m[6], m21 = matrix.m[7], m22 = matrix.m[8],
            residualDeg = residualDeg,
            shotsUsed = shotsUsed,
            knownLat = knownLat,
            knownLon = knownLon,
            updatedAtMillis = updatedAtMillis
        )
    }
}

@Entity(tableName = "observation_history")
data class ObservationHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestampMillis: Long,
    val latitudeDeg: Double,
    val longitudeDeg: Double,
    val errorRadiusKm: Double,
    val matchedStars: Int,
    val rmsArcsec: Double,
    val shotCount: Int,
    val isCalibrated: Boolean,
    val nearestCity: String,
    val nearestCityDistKm: Double,
    val nearestCityDir: String,
    val lensId: String,
    val isTestMode: Boolean
)

@Dao
interface CalibrationDao {
    @Query("SELECT * FROM lens_calibrations ORDER BY updatedAtMillis DESC")
    fun getAllCalibrations(): Flow<List<CalibrationEntity>>

    @Query("SELECT * FROM lens_calibrations WHERE lensId = :lensId")
    fun observeCalibrationForLens(lensId: String): Flow<CalibrationEntity?>

    @Query("SELECT * FROM lens_calibrations WHERE lensId = :lensId")
    suspend fun getCalibrationForLens(lensId: String): CalibrationEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCalibration(entity: CalibrationEntity)

    @Query("DELETE FROM lens_calibrations WHERE lensId = :lensId")
    suspend fun deleteCalibration(lensId: String)
}

@Dao
interface ObservationHistoryDao {
    @Query("SELECT * FROM observation_history ORDER BY timestampMillis DESC")
    fun getAllObservations(): Flow<List<ObservationHistoryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertObservation(entity: ObservationHistoryEntity): Long

    @Query("DELETE FROM observation_history WHERE id = :id")
    suspend fun deleteObservationById(id: Long)

    @Query("DELETE FROM observation_history")
    suspend fun clearAll()
}

@Database(
    entities = [CalibrationEntity::class, ObservationHistoryEntity::class],
    version = 1,
    exportSchema = false
)
abstract class NajmDatabase : RoomDatabase() {
    abstract fun calibrationDao(): CalibrationDao
    abstract fun observationHistoryDao(): ObservationHistoryDao

    companion object {
        @Volatile
        private var instance: NajmDatabase? = null

        fun getInstance(context: Context): NajmDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    NajmDatabase::class.java,
                    "najm_offline.db"
                ).build().also { instance = it }
            }
        }
    }
}

class NajmRepository(private val db: NajmDatabase) {
    val allCalibrations: Flow<List<CalibrationEntity>> = db.calibrationDao().getAllCalibrations()
    val allObservations: Flow<List<ObservationHistoryEntity>> = db.observationHistoryDao().getAllObservations()

    fun observeCalibration(lensId: String): Flow<CalibrationEntity?> =
        db.calibrationDao().observeCalibrationForLens(lensId)

    suspend fun getCalibration(lensId: String): CalibrationEntity? =
        db.calibrationDao().getCalibrationForLens(lensId)

    suspend fun saveCalibration(entity: CalibrationEntity) =
        db.calibrationDao().upsertCalibration(entity)

    suspend fun deleteCalibration(lensId: String) =
        db.calibrationDao().deleteCalibration(lensId)

    suspend fun saveObservation(entity: ObservationHistoryEntity): Long =
        db.observationHistoryDao().insertObservation(entity)

    suspend fun deleteObservation(id: Long) =
        db.observationHistoryDao().deleteObservationById(id)

    suspend fun clearHistory() =
        db.observationHistoryDao().clearAll()
}
