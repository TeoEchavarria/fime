package com.fime.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import com.fime.data.db.dao.InstrumentoDao
import com.fime.data.db.dao.MovimientoDao
import com.fime.data.db.dao.PaymentScenarioDao
import com.fime.data.db.dao.ReglaConceptoDao
import com.fime.data.db.dao.SmsNoReconocidoDao
import com.fime.data.db.dao.StatementDao
import com.fime.data.db.entity.Instrumento
import com.fime.data.db.entity.Movimiento
import com.fime.data.db.entity.PaymentScenario
import com.fime.data.db.entity.ReglaConcepto
import com.fime.data.db.entity.SmsNoReconocido
import com.fime.data.db.entity.Statement

/**
 * Base de datos local. Nunca sale del dispositivo: la app no tiene permiso de red.
 */
@Database(
    entities = [
        Instrumento::class,
        Statement::class,
        Movimiento::class,
        PaymentScenario::class,
        SmsNoReconocido::class,
        ReglaConcepto::class,
    ],
    version = 7,
    exportSchema = true,
)
@TypeConverters(Converters::class)
abstract class FimeDatabase : RoomDatabase() {

    abstract fun instrumentoDao(): InstrumentoDao
    abstract fun statementDao(): StatementDao
    abstract fun movimientoDao(): MovimientoDao
    abstract fun paymentScenarioDao(): PaymentScenarioDao
    abstract fun smsNoReconocidoDao(): SmsNoReconocidoDao
    abstract fun reglaConceptoDao(): ReglaConceptoDao

    companion object {
        private const val NOMBRE_DB = "fime.db"

        @Volatile
        private var instancia: FimeDatabase? = null

        fun obtener(context: Context): FimeDatabase =
            instancia ?: synchronized(this) {
                instancia ?: construir(context).also { instancia = it }
            }

        private fun construir(context: Context): FimeDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                FimeDatabase::class.java,
                NOMBRE_DB,
            )
                .addMigrations(MIGRACION_1_2, MIGRACION_2_3, MIGRACION_3_4, MIGRACION_4_5, MIGRACION_5_6, MIGRACION_6_7)
                .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
                .build()
    }
}
