package com.fime.data.db

import androidx.room.TypeConverter
import com.fime.data.db.entity.FuenteMovimiento
import com.fime.data.db.entity.TipoInstrumento
import com.fime.data.db.entity.TipoMovimiento

/**
 * Los enums se guardan por nombre (no por ordinal) para que reordenar las
 * constantes no corrompa los datos ya persistidos.
 */
class Converters {

    @TypeConverter
    fun tipoInstrumentoToString(value: TipoInstrumento): String = value.name

    @TypeConverter
    fun stringToTipoInstrumento(value: String): TipoInstrumento = TipoInstrumento.valueOf(value)

    @TypeConverter
    fun tipoMovimientoToString(value: TipoMovimiento): String = value.name

    @TypeConverter
    fun stringToTipoMovimiento(value: String): TipoMovimiento = TipoMovimiento.valueOf(value)

    @TypeConverter
    fun fuenteToString(value: FuenteMovimiento): String = value.name

    @TypeConverter
    fun stringToFuente(value: String): FuenteMovimiento = FuenteMovimiento.valueOf(value)
}
