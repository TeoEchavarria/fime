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

/**
 * v7 -> v8: categorías de gasto (Personal, Alimentación, Transporte, Varios).
 *
 * `categoriaId` entra como columna suelta, sin clave foránea: declararla
 * obligaría a recrear `movimiento` e `instrumento`, y ahí vive el histórico que
 * el usuario no puede volver a capturar. La integridad la sostiene
 * `CategoriaRepository`, que reasigna a Varios antes de borrar una categoría.
 */
val MIGRACION_7_8 = object : Migration(7, 8) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS categoria (
                id INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT,
                nombre TEXT NOT NULL,
                colorIndex INTEGER NOT NULL,
                orden INTEGER NOT NULL,
                esBase INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_categoria_nombre ON categoria(nombre)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS regla_categoria (
                comercio TEXT NOT NULL PRIMARY KEY,
                categoriaId INTEGER NOT NULL,
                FOREIGN KEY(categoriaId) REFERENCES categoria(id) ON DELETE CASCADE
            )
            """.trimIndent()
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS index_regla_categoria_categoriaId " +
                "ON regla_categoria(categoriaId)"
        )

        db.execSQL("ALTER TABLE movimiento ADD COLUMN categoriaId INTEGER")
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS index_movimiento_categoriaId " +
                "ON movimiento(categoriaId)"
        )
        db.execSQL("ALTER TABLE instrumento ADD COLUMN categoriaId INTEGER")

        sembrarCategorias(db)
    }
}

/**
 * v8 -> v9: bolsillos (topes de gasto por periodo).
 *
 * `bolsilloId` entra como columna suelta en `categoria`, sin clave foránea, por
 * la misma razón que `categoriaId` en `movimiento`: no recrear tablas donde
 * vive el histórico. Todas las categorías arrancan sin bolsillo.
 */
val MIGRACION_8_9 = object : Migration(8, 9) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS bolsillo (
                id INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT,
                nombre TEXT NOT NULL,
                tope REAL NOT NULL,
                periodicidad TEXT NOT NULL,
                diaInicio INTEGER NOT NULL,
                colorIndex INTEGER NOT NULL,
                orden INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_bolsillo_nombre ON bolsillo(nombre)")
        db.execSQL("ALTER TABLE categoria ADD COLUMN bolsilloId INTEGER")
    }
}

/** v9 -> v10: el usuario elige qué bolsillos se ven en el reloj. */
val MIGRACION_9_10 = object : Migration(9, 10) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // Los que ya existen se siguen viendo en el reloj, como hasta ahora.
        db.execSQL("ALTER TABLE bolsillo ADD COLUMN mostrarEnReloj INTEGER NOT NULL DEFAULT 1")
    }
}

/** v10 -> v11: qué bolsillos salen en el tile del reloj, y su emoji. */
val MIGRACION_10_11 = object : Migration(10, 11) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE bolsillo ADD COLUMN mostrarEnTile INTEGER NOT NULL DEFAULT 0")
        // Vacío: los que ya existen usan el emoji que sugiere su nombre (Bolsillo.emojiVisible).
        db.execSQL("ALTER TABLE bolsillo ADD COLUMN emoji TEXT NOT NULL DEFAULT ''")
    }
}

/** v11 -> v12: dónde se hizo cada movimiento (latitud, longitud y precisión del fix). */
val MIGRACION_11_12 = object : Migration(11, 12) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE movimiento ADD COLUMN latitud REAL")
        db.execSQL("ALTER TABLE movimiento ADD COLUMN longitud REAL")
        db.execSQL("ALTER TABLE movimiento ADD COLUMN precisionMetros REAL")
    }
}

/**
 * v12 -> v13: en el reloj se ven «Otros» y «Personal» en lugar de «Mercado» y
 * «Transporte». Sin cambios de esquema: solo datos, para no tener que tocarlo a
 * mano en el teléfono.
 *
 * Si todavía no hay un bolsillo «Otros» (o «Personal»), el de «Mercado» (o
 * «Transporte») toma ese nombre y conserva tope, categorías e historial. Luego
 * esos dos quedan visibles en el reloj y como los destacados de sus tiles; el
 * resto deja de estar destacado en el tile.
 */
val MIGRACION_12_13 = object : Migration(12, 13) {
    override fun migrate(db: SupportSQLiteDatabase) {
        listOf("Mercado" to "Otros", "Transporte" to "Personal").forEach { (viejo, nuevo) ->
            db.execSQL(
                "UPDATE bolsillo SET nombre = ?, emoji = '' WHERE nombre = ? COLLATE NOCASE " +
                    "AND NOT EXISTS (SELECT 1 FROM bolsillo WHERE nombre = ? COLLATE NOCASE)",
                arrayOf(nuevo, viejo, nuevo),
            )
        }
        db.execSQL(
            "UPDATE bolsillo SET mostrarEnTile = " +
                "CASE WHEN nombre IN ('Otros', 'Personal') COLLATE NOCASE THEN 1 ELSE 0 END",
        )
        db.execSQL(
            "UPDATE bolsillo SET mostrarEnReloj = 1 WHERE nombre IN ('Otros', 'Personal') COLLATE NOCASE",
        )
    }
}

/**
 * Inserta las cuatro categorías base con ids fijos.
 *
 * Corre en la migración y también al crear la base desde cero: sin ellas, una
 * instalación nueva no tendría dónde caer lo no clasificado. Los ids son
 * literales porque el código los nombra (`Categoria.VARIOS`), así que no pueden
 * depender del orden de inserción.
 */
fun sembrarCategorias(db: SupportSQLiteDatabase) {
    com.fime.data.db.entity.Categoria.BASE.forEach { categoria ->
        db.execSQL(
            "INSERT OR IGNORE INTO categoria (id, nombre, colorIndex, orden, esBase) " +
                "VALUES (?, ?, ?, ?, 1)",
            arrayOf(
                categoria.id,
                categoria.nombre,
                categoria.colorIndex,
                categoria.orden,
            ),
        )
    }
}
