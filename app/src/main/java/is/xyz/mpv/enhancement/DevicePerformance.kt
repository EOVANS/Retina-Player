package `is`.xyz.mpv.enhancement

import android.os.Build
import android.content.Context
import java.util.Locale

internal enum class PerformanceTier(val label: String, val superRes: SuperResMode) {
    A_PLUS("A+", SuperResMode.ANIME4K_B),
    A("A", SuperResMode.ANIME4K_A),
    B_PLUS("B+", SuperResMode.ANIME4K_A),
    B("B", SuperResMode.OFF),
    C("C", SuperResMode.OFF),
    UNKNOWN("UNKNOW", SuperResMode.OFF)
}

internal object DevicePerformance {
    private val snapdragonModel = Regex("""\bSNAPDRAGON\s+(?:8(?:S|\s*\+)?\s*(?:ELITE|GEN\s*([1-9][0-9]*))|([4-8][0-9]{2}))""")
    private val lowerSnapdragonSeries = Regex("""\bSNAPDRAGON\s+[467](?:S|\s*\+)?\s*GEN\s*[0-9]+""")
    private val dimensityModel = Regex("""\bDIMENSITY\s*([0-9]{4,})""")
    private val kirinModel = Regex("""\bKIRIN\s*([0-9]{3,})""")
    private val chipsetCode = Regex("""\b(?:(?:SM|SDM|MT)[0-9]{3,5}|HI[0-9A-F]{4})""")
    private val aPlusCodes = setOf("SM8635", "SM8650", "SM8735", "SM8750", "SM8845", "SM8850", "SM8875", "SM8950", "SM8975")
    private val aCodes = setOf("SM8250", "SM8350", "SM8450", "SM8475", "SM8550")
    private val dimensityLowerCodes = setOf("MT6835", "MT6878", "MT6886")

    val identifiers: List<String>
        get() = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(Build.SOC_MODEL)
            add(Build.HARDWARE)
            add(Build.BOARD)
            add(Build.DEVICE)
        }.filter { it.isNotBlank() && !it.equals("unknown", ignoreCase = true) }

    val tier: PerformanceTier by lazy {
        identifiers.asSequence().map(::classify)
            .firstOrNull { it != PerformanceTier.UNKNOWN } ?: PerformanceTier.UNKNOWN
    }

    val superRes: SuperResMode get() = tier.superRes

    val interpolation: InterpMode
        get() = if (tier in setOf(PerformanceTier.A_PLUS, PerformanceTier.A) &&
            CapabilityDetector.isSupportedNpuDevice()) InterpMode.AUTO else InterpMode.OFF

    fun temporalInterpolation(context: Context): Boolean =
        tier in setOf(PerformanceTier.A_PLUS, PerformanceTier.A) &&
            CapabilityDetector.glesVersion(context) >= 0x30000 &&
            (!AnvilBridge.FEATURE_IMPLEMENTED || interpolation == InterpMode.OFF)

    fun classify(raw: String): PerformanceTier {
        val model = raw.uppercase(Locale.ROOT)
        snapdragonModel.find(model)?.let { match ->
            val generation = match.groupValues[1].toIntOrNull()
            if (generation != null) return if (generation >= 3) PerformanceTier.A_PLUS else PerformanceTier.A
            if (match.value.contains("ELITE")) return PerformanceTier.A_PLUS
            val number = match.groupValues[2].toIntOrNull()
            if (number in listOf(865, 870, 888)) return PerformanceTier.A
            if (number != null && number in 400..799) return PerformanceTier.B
        }
        if (lowerSnapdragonSeries.containsMatchIn(model)) return PerformanceTier.B
        dimensityModel.find(model)?.groupValues?.get(1)?.toIntOrNull()?.let { number ->
            return when (number) {
                in 9300..9999 -> PerformanceTier.A_PLUS
                9000, 9200 -> PerformanceTier.B_PLUS
                in 6000..7999 -> PerformanceTier.B
                else -> PerformanceTier.UNKNOWN
            }
        }
        kirinModel.find(model)?.groupValues?.get(1)?.toIntOrNull()?.let { number ->
            return when (number) {
                810, 970, 985 -> PerformanceTier.C
                in 990..9999 -> PerformanceTier.B
                else -> PerformanceTier.UNKNOWN
            }
        }
        return when (val code = chipsetCode.find(model)?.value ?: model.trim()) {
            in aPlusCodes, in setOf("PINEAPPLE", "SUN", "KERA", "PAKALA"), "MT6989", "MT6991", "MT6993" ->
                PerformanceTier.A_PLUS
            in aCodes, "KONA", "LAHAINA", "TARO", "WAIPIO", "KALAMA" -> PerformanceTier.A
            "MT6983", "MT6985" -> PerformanceTier.B_PLUS
            "HI3670", "HI6280" -> PerformanceTier.C
            "HI3690", "HI36A0", "BALTIMORE" -> PerformanceTier.B
            in dimensityLowerCodes -> PerformanceTier.B
            else -> if (code.matches(Regex("""(?:SM|SDM)[467][0-9]{2,3}"""))) PerformanceTier.B
                else PerformanceTier.UNKNOWN
        }
    }
}
