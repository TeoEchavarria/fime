package com.fime.data.db

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * v1 → v2: soporte para créditos con cuota fija (préstamos).
 *
 * Se añaden columnas nulables en vez de recrear las tablas para no perder los
 * movimientos ya capturados por SMS. El valor `CREDITO` del enum
 * [com.fime.data.db.entity.TipoInstrumento] no requiere cambio de esquema porque
 * los enums se guardan como texto.
 */
val MIGRACION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE instrumento ADD COLUMN valorInicial REAL")
        db.execSQL("ALTER TABLE statement ADD COLUMN saldoCapital REAL")
        db.execSQL("ALTER TABLE statement ADD COLUMN cuotaNumero INTEGER")
    }
}

/**
 * v2 → v3: se separa la deuda total de la cuota del mes.
 *
 * Antes la deuda de un crédito se leía de `pagoTotal`, que en ese producto es la
 * cuota fija mensual y no lo que se debe. `saldoTotal` guarda la cifra correcta.
 */
val MIGRACION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE statement ADD COLUMN saldoTotal REAL")
        // En tarjetas ambas cifras coinciden, así que se rellena con lo que ya había.
        db.execSQL("UPDATE statement SET saldoTotal = pagoTotal WHERE saldoTotal IS NULL")
    }
}

/** v3 → v4: marca de cuenta predeterminada. */
val MIGRACION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE instrumento ADD COLUMN esPredeterminada INTEGER NOT NULL DEFAULT 0")
    }
}

/** v4 → v5: color elegible por el usuario. */
val MIGRACION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE instrumento ADD COLUMN colorIndex INTEGER")
    }
}

/** v5 → v6: reglas "este concepto siempre es de esta tarjeta". */
val MIGRACION_5_6 = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS regla_concepto (
                concepto TEXT NOT NULL PRIMARY KEY,
                instrumentoId INTEGER NOT NULL,
                FOREIGN KEY(instrumentoId) REFERENCES instrumento(id) ON DELETE CASCADE
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS index_regla_concepto_instrumentoId ON regla_concepto(instrumentoId)")
    }
}

/** v6 -> v7: deuda en moneda distinta al peso, guardada sin convertir. */
val MIGRACION_6_7 = object : Migration(6, 7) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE statement ADD COLUMN saldoOtraMoneda REAL")
        db.execSQL("ALTER TABLE statement ADD COLUMN otraMoneda TEXT")
    }
}
