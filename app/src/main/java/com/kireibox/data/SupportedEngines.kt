package com.kireibox.data

/** The only engines exposed by KireiBox. */
object SupportedEngines {
    @JvmField
    val ALL: Set<EngineType> =
        setOf(
            EngineType.KIRIKIRI,
            EngineType.ONS,
            EngineType.TYRANO,
            EngineType.ARTEMIS,
            EngineType.SIGLUS,
            EngineType.FVP,
            EngineType.REALLIVE,
            EngineType.AVG32,
            EngineType.UK2,
            EngineType.ANDROID_APP,
            EngineType.WINDOWS,
        )

    @JvmStatic
    fun contains(engine: EngineType?): Boolean = engine != null && ALL.contains(engine)
}
