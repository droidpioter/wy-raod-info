package com.wyoroad.conditions.data.reference

import com.wyoroad.conditions.data.model.LatLngPoint
import com.wyoroad.conditions.data.model.RoadRoute

/**
 * Statyczna baza referencyjna korytarzy drogowych Wyoming (współrzędne GPS i słupki milowe).
 * NIE zawiera żadnych fałszywych stanów nawierzchni ani limitów VSL — służy wyłącznie do:
 * 1. Odwzorowania wszystkich oficjalnych odcinków I-80 publikowanych na wyoroad.info
 *    ściśle z zachodu na wschód (Granica UT MM 0 -> Granica NE MM 402),
 * 2. Przypisania geometrii do mapy OSM,
 * 3. Wyznaczenia najbliższego odcinka dla opcjonalnej lokalizacji kierowcy.
 */
object WyomingCorridorCatalog {

    data class CorridorReference(
        val id: String,
        val route: RoadRoute,
        val routeLabel: String,
        val fromLocation: String,
        val toLocation: String,
        val mileStart: Double,
        val mileEnd: Double,
        val defaultMaxMph: Int,
        val keywords: List<String>,
        val geometry: List<LatLngPoint>
    ) {
        val displayName: String get() = "$fromLocation – $toLocation"
        val centerLat: Double get() = geometry.map { it.lat }.average()
        val centerLng: Double get() = geometry.map { it.lng }.average()
    }

    // Wszystkie 32 oficjalne odcinki I-80 z zachodu na wschód (tak jak na WRR.RoutesResults?SelectedRoute=I80)
    val i80Segments: List<CorridorReference> = listOf(
        CorridorReference(
            id = "I80_MM0_6",
            route = RoadRoute.I80,
            routeLabel = "I-80",
            fromLocation = "Granica UT",
            toLocation = "Evanston",
            mileStart = 0.0,
            mileEnd = 6.0,
            defaultMaxMph = 75,
            keywords = listOf("utah state line", "evanston poe", "port of entry", "evanston", "exit 3", "exit 5", "bear river"),
            geometry = listOf(LatLngPoint(41.2636, -111.0468), LatLngPoint(41.2683, -110.9632))
        ),
        CorridorReference(
            id = "I80_MM6_18",
            route = RoadRoute.I80,
            routeLabel = "I-80",
            fromLocation = "Evanston",
            toLocation = "Zjazd 18 (US-189)",
            mileStart = 6.0,
            mileEnd = 18.0,
            defaultMaxMph = 80,
            keywords = listOf("first divide", "painter", "us 189", "us189", "exit 18"),
            geometry = listOf(LatLngPoint(41.2683, -110.9632), LatLngPoint(41.2980, -110.7450))
        ),
        CorridorReference(
            id = "I80_MM18_30",
            route = RoadRoute.I80,
            routeLabel = "I-80",
            fromLocation = "Zjazd 18 (US-189)",
            toLocation = "Zjazd 30 (Bigelow Rd)",
            mileStart = 18.0,
            mileEnd = 30.0,
            defaultMaxMph = 80,
            keywords = listOf("exit 24", "leroy", "french"),
            geometry = listOf(LatLngPoint(41.2980, -110.7450), LatLngPoint(41.3264, -110.5620))
        ),
        CorridorReference(
            id = "I80_MM30_39",
            route = RoadRoute.I80,
            routeLabel = "I-80",
            fromLocation = "Zjazd 30 (Bigelow Rd)",
            toLocation = "Zjazd 39 (Lyman / WY-412)",
            mileStart = 30.0,
            mileEnd = 39.0,
            defaultMaxMph = 80,
            keywords = listOf("exit 30", "bigelow", "exit 34", "fort bridger", "ft bridger", "lyman", "wy 412", "wy 414", "urie"),
            geometry = listOf(LatLngPoint(41.3264, -110.5620), LatLngPoint(41.3390, -110.3520))
        ),
        CorridorReference(
            id = "I80_MM39_57",
            route = RoadRoute.I80,
            routeLabel = "I-80",
            fromLocation = "Zjazd 39 (WY-412)",
            toLocation = "MM 57 (Granica pow. Sweetwater)",
            mileStart = 39.0,
            mileEnd = 57.0,
            defaultMaxMph = 80,
            keywords = listOf("exit 39", "exit 41", "exit 48", "church butte", "three sisters"),
            geometry = listOf(LatLngPoint(41.3390, -110.3520), LatLngPoint(41.4480, -110.1020))
        ),
        CorridorReference(
            id = "I80_MM57_66",
            route = RoadRoute.I80,
            routeLabel = "I-80",
            fromLocation = "MM 57",
            toLocation = "Zjazd 66 (Granger Jct)",
            mileStart = 57.0,
            mileEnd = 66.0,
            defaultMaxMph = 80,
            keywords = listOf("exit 57", "milepost 57", "mp 57", "county line", "blacks fork"),
            geometry = listOf(LatLngPoint(41.4480, -110.1020), LatLngPoint(41.5250, -109.9610))
        ),
        CorridorReference(
            id = "I80_MM66_83",
            route = RoadRoute.I80,
            routeLabel = "I-80",
            fromLocation = "Zjazd 66 (Granger Jct)",
            toLocation = "Zjazd 83 (La Barge Rd)",
            mileStart = 66.0,
            mileEnd = 83.0,
            defaultMaxMph = 80,
            keywords = listOf("exit 66", "granger", "exit 68", "little america", "peru hill", "wy 372", "wy372"),
            geometry = listOf(LatLngPoint(41.5250, -109.9610), LatLngPoint(41.5450, -109.6850))
        ),
        CorridorReference(
            id = "I80_MM83_91",
            route = RoadRoute.I80,
            routeLabel = "I-80",
            fromLocation = "Zjazd 83 (La Barge Rd)",
            toLocation = "Zjazd 91 (Green River)",
            mileStart = 83.0,
            mileEnd = 91.0,
            defaultMaxMph = 75,
            keywords = listOf("exit 83", "la barge", "labarge", "exit 85", "exit 89", "flaming gorge", "green river", "tunnel", "covered wagon"),
            geometry = listOf(LatLngPoint(41.5450, -109.6850), LatLngPoint(41.5286, -109.4662))
        ),
        CorridorReference(
            id = "I80_MM91_104",
            route = RoadRoute.I80,
            routeLabel = "I-80",
            fromLocation = "Zjazd 91 (Green River)",
            toLocation = "Zjazd 104 (Rock Springs)",
            mileStart = 91.0,
            mileEnd = 104.0,
            defaultMaxMph = 75,
            keywords = listOf("exit 91", "exit 99", "exit 102", "pilot butte", "rock springs west", "rock springs", "purple sage", "foothill", "elk st", "dewitt"),
            geometry = listOf(LatLngPoint(41.5286, -109.4662), LatLngPoint(41.5875, -109.2029))
        ),
        CorridorReference(
            id = "I80_MM104_111",
            route = RoadRoute.I80,
            routeLabel = "I-80",
            fromLocation = "Zjazd 104 (Rock Springs)",
            toLocation = "Zjazd 111 (Airport / Baxter Rd)",
            mileStart = 104.0,
            mileEnd = 111.0,
            defaultMaxMph = 80,
            keywords = listOf("exit 104", "exit 107", "rock springs east", "rock springs airport"),
            geometry = listOf(LatLngPoint(41.5875, -109.2029), LatLngPoint(41.6150, -109.0850))
        ),
        CorridorReference(
            id = "I80_MM111_130",
            route = RoadRoute.I80,
            routeLabel = "I-80",
            fromLocation = "Zjazd 111 (Baxter Rd)",
            toLocation = "Zjazd 130 (Point of Rocks)",
            mileStart = 111.0,
            mileEnd = 130.0,
            defaultMaxMph = 80,
            keywords = listOf("exit 111", "baxter", "exit 122", "point of rocks", "superior", "ten mile", "10 mile", "salt wells", "thayer"),
            geometry = listOf(LatLngPoint(41.6150, -109.0850), LatLngPoint(41.6780, -108.7850))
        ),
        CorridorReference(
            id = "I80_MM130_142",
            route = RoadRoute.I80,
            routeLabel = "I-80",
            fromLocation = "Zjazd 130 (Point of Rocks)",
            toLocation = "Zjazd 142 (Bitter Creek)",
            mileStart = 130.0,
            mileEnd = 142.0,
            defaultMaxMph = 80,
            keywords = listOf("exit 130", "black butte", "exit 136"),
            geometry = listOf(LatLngPoint(41.6780, -108.7850), LatLngPoint(41.6620, -108.5620))
        ),
        CorridorReference(
            id = "I80_MM142_158",
            route = RoadRoute.I80,
            routeLabel = "I-80",
            fromLocation = "Zjazd 142 (Bitter Creek)",
            toLocation = "Zjazd 158 (Tipton Rd)",
            mileStart = 142.0,
            mileEnd = 158.0,
            defaultMaxMph = 80,
            keywords = listOf("exit 142", "bitter creek", "patrick draw", "exit 150", "table rock", "exit 156", "tipton"),
            geometry = listOf(LatLngPoint(41.6620, -108.5620), LatLngPoint(41.6532, -108.2850))
        ),
        CorridorReference(
            id = "I80_MM158_173",
            route = RoadRoute.I80,
            routeLabel = "I-80",
            fromLocation = "Zjazd 158 (Tipton Rd)",
            toLocation = "Wamsutter (Zjazd 173)",
            mileStart = 158.0,
            mileEnd = 173.0,
            defaultMaxMph = 80,
            keywords = listOf("exit 158", "exit 166", "red desert"),
            geometry = listOf(LatLngPoint(41.6532, -108.2850), LatLngPoint(41.6736, -107.9717))
        ),
        CorridorReference(
            id = "I80_MM173_187",
            route = RoadRoute.I80,
            routeLabel = "I-80",
            fromLocation = "Wamsutter (Zjazd 173)",
            toLocation = "Zjazd 187 (Creston Jct)",
            mileStart = 173.0,
            mileEnd = 187.0,
            defaultMaxMph = 80,
            keywords = listOf("exit 173", "wamsutter", "exit 184", "continental divide"),
            geometry = listOf(LatLngPoint(41.6736, -107.9717), LatLngPoint(41.7160, -107.7210))
        ),
        CorridorReference(
            id = "I80_MM187_214",
            route = RoadRoute.I80,
            routeLabel = "I-80",
            fromLocation = "Zjazd 187 (Creston Jct)",
            toLocation = "Rawlins",
            mileStart = 187.0,
            mileEnd = 214.0,
            defaultMaxMph = 80,
            keywords = listOf("exit 187", "creston", "exit 196", "exit 201", "hadsell", "exit 206", "exit 209", "exit 211", "knobs", "riner", "cherokee", "rawlins west"),
            geometry = listOf(LatLngPoint(41.7160, -107.7210), LatLngPoint(41.7911, -107.2387))
        ),
        CorridorReference(
            id = "I80_MM214_235",
            route = RoadRoute.I80,
            routeLabel = "I-80",
            fromLocation = "Rawlins",
            toLocation = "Zjazd 235 (Walcott Jct)",
            mileStart = 214.0,
            mileEnd = 235.0,
            defaultMaxMph = 80,
            keywords = listOf("rawlins", "rawlins east", "exit 214", "exit 215", "exit 219", "exit 221", "sinclair", "parco", "fort steele", "ft steele", "exit 228"),
            geometry = listOf(LatLngPoint(41.7911, -107.2387), LatLngPoint(41.7780, -106.8260))
        ),
        CorridorReference(
            id = "I80_MM235_255",
            route = RoadRoute.I80,
            routeLabel = "I-80",
            fromLocation = "Zjazd 235 (Walcott Jct)",
            toLocation = "Zjazd 255 (WY-72 / Elk Mtn)",
            mileStart = 235.0,
            mileEnd = 255.0,
            defaultMaxMph = 80,
            keywords = listOf("exit 235", "walcott", "exit 238", "hanna", "dana ridge", "halleck", "halleck ridge", "pass creek", "rattlesnake"),
            geometry = listOf(LatLngPoint(41.7780, -106.8260), LatLngPoint(41.7222, -106.4170))
        ),
        CorridorReference(
            id = "I80_MM255_267",
            route = RoadRoute.I80,
            routeLabel = "I-80",
            fromLocation = "Zjazd 255 (WY-72)",
            toLocation = "Zjazd 267 (Wagonhound Rd)",
            mileStart = 255.0,
            mileEnd = 267.0,
            defaultMaxMph = 75,
            keywords = listOf("exit 255", "wy 72", "wy72", "elk mountain", "elk mtn", "exit 260", "peterson"),
            geometry = listOf(LatLngPoint(41.7222, -106.4170), LatLngPoint(41.6350, -106.2650))
        ),
        CorridorReference(
            id = "I80_MM267_272",
            route = RoadRoute.I80,
            routeLabel = "I-80",
            fromLocation = "Zjazd 267 (Wagonhound Rd)",
            toLocation = "Arlington (Zjazd 272)",
            mileStart = 267.0,
            mileEnd = 272.0,
            defaultMaxMph = 75,
            keywords = listOf("exit 267", "wagonhound", "foot creek"),
            geometry = listOf(LatLngPoint(41.6350, -106.2650), LatLngPoint(41.5990, -106.2080))
        ),
        CorridorReference(
            id = "I80_MM272_279",
            route = RoadRoute.I80,
            routeLabel = "I-80",
            fromLocation = "Arlington (Zjazd 272)",
            toLocation = "Zjazd 279 (Cooper Cove Rd)",
            mileStart = 272.0,
            mileEnd = 279.0,
            defaultMaxMph = 75,
            keywords = listOf("exit 272", "arlington", "bengough"),
            geometry = listOf(LatLngPoint(41.5990, -106.2080), LatLngPoint(41.5380, -106.1050))
        ),
        CorridorReference(
            id = "I80_MM279_290",
            route = RoadRoute.I80,
            routeLabel = "I-80",
            fromLocation = "Zjazd 279 (Cooper Cove Rd)",
            toLocation = "Zjazd 290 (Quealy Dome)",
            mileStart = 279.0,
            mileEnd = 290.0,
            defaultMaxMph = 75,
            keywords = listOf("exit 279", "cooper cove", "strouss", "strouss hill"),
            geometry = listOf(LatLngPoint(41.5380, -106.1050), LatLngPoint(41.4860, -105.9120))
        ),
        CorridorReference(
            id = "I80_MM290_313",
            route = RoadRoute.I80,
            routeLabel = "I-80",
            fromLocation = "Zjazd 290 (Quealy Dome)",
            toLocation = "Laramie",
            mileStart = 290.0,
            mileEnd = 313.0,
            defaultMaxMph = 75,
            keywords = listOf("exit 290", "quealy", "quealy dome", "exit 297", "herrick", "herrick lane", "sprague", "exit 310", "exit 311", "laramie west", "laramie", "curtis", "snowy range"),
            geometry = listOf(LatLngPoint(41.4860, -105.9120), LatLngPoint(41.3114, -105.5911))
        ),
        CorridorReference(
            id = "I80_MM313_323",
            route = RoadRoute.I80,
            routeLabel = "I-80",
            fromLocation = "Laramie",
            toLocation = "Zjazd 323 (Happy Jack / Summit)",
            mileStart = 313.0,
            mileEnd = 323.0,
            defaultMaxMph = 75,
            keywords = listOf("exit 313", "laramie east", "telephone canyon", "exit 316", "exit 323", "happy jack", "summit", "lincoln monument", "wy 210"),
            geometry = listOf(LatLngPoint(41.3114, -105.5911), LatLngPoint(41.2360, -105.4370))
        ),
        CorridorReference(
            id = "I80_MM323_335",
            route = RoadRoute.I80,
            routeLabel = "I-80",
            fromLocation = "Zjazd 323 (Happy Jack Rd)",
            toLocation = "Zjazd 335 (Buford)",
            mileStart = 323.0,
            mileEnd = 335.0,
            defaultMaxMph = 75,
            keywords = listOf("exit 329", "vedauwoo", "lone tree"),
            geometry = listOf(LatLngPoint(41.2360, -105.4370), LatLngPoint(41.1860, -105.3020))
        ),
        CorridorReference(
            id = "I80_MM335_348",
            route = RoadRoute.I80,
            routeLabel = "I-80",
            fromLocation = "Zjazd 335 (Buford)",
            toLocation = "Zjazd 348 (Otto Rd)",
            mileStart = 335.0,
            mileEnd = 348.0,
            defaultMaxMph = 75,
            keywords = listOf("exit 335", "buford", "exit 339", "exit 342", "harriman", "remount", "granite", "exit 345", "warren"),
            geometry = listOf(LatLngPoint(41.1860, -105.3020), LatLngPoint(41.1320, -105.0520))
        ),
        CorridorReference(
            id = "I80_MM348_359",
            route = RoadRoute.I80,
            routeLabel = "I-80",
            fromLocation = "Zjazd 348 (Otto Rd)",
            toLocation = "Zjazd 359 (Węzeł I-25)",
            mileStart = 348.0,
            mileEnd = 359.0,
            defaultMaxMph = 75,
            keywords = listOf("exit 348", "otto", "mp 353", "mm 353", "exit 357", "exit 358", "roundtop", "cheyenne west", "wy 225"),
            geometry = listOf(LatLngPoint(41.1320, -105.0520), LatLngPoint(41.1235, -104.8550))
        ),
        CorridorReference(
            id = "I80_MM359_364",
            route = RoadRoute.I80,
            routeLabel = "I-80",
            fromLocation = "Zjazd 359 (Węzeł I-25)",
            toLocation = "Zjazd 364 (College Dr / Cheyenne)",
            mileStart = 359.0,
            mileEnd = 364.0,
            defaultMaxMph = 75,
            keywords = listOf("exit 359", "jct i-25", "exit 362", "cheyenne", "central ave", "parsley"),
            geometry = listOf(LatLngPoint(41.1235, -104.8550), LatLngPoint(41.1350, -104.7650))
        ),
        CorridorReference(
            id = "I80_MM364_370",
            route = RoadRoute.I80,
            routeLabel = "I-80",
            fromLocation = "Zjazd 364 (College Dr)",
            toLocation = "Zjazd 370 (Archer)",
            mileStart = 364.0,
            mileEnd = 370.0,
            defaultMaxMph = 80,
            keywords = listOf("exit 364", "college drive", "college dr", "exit 367", "campstool", "cheyenne east"),
            geometry = listOf(LatLngPoint(41.1350, -104.7650), LatLngPoint(41.1480, -104.6450))
        ),
        CorridorReference(
            id = "I80_MM370_377",
            route = RoadRoute.I80,
            routeLabel = "I-80",
            fromLocation = "Zjazd 370 (Archer)",
            toLocation = "Zjazd 377 (WY-217 / Hillsdale)",
            mileStart = 370.0,
            mileEnd = 377.0,
            defaultMaxMph = 80,
            keywords = listOf("exit 370", "archer"),
            geometry = listOf(LatLngPoint(41.1480, -104.6450), LatLngPoint(41.1580, -104.5150))
        ),
        CorridorReference(
            id = "I80_MM377_401",
            route = RoadRoute.I80,
            routeLabel = "I-80",
            fromLocation = "Zjazd 377 (WY-217)",
            toLocation = "Pine Bluffs (Zjazd 401)",
            mileStart = 377.0,
            mileEnd = 401.0,
            defaultMaxMph = 80,
            keywords = listOf("exit 377", "wy 217", "hillsdale", "exit 386", "burns", "carpenter", "egbert", "exit 391"),
            geometry = listOf(LatLngPoint(41.1580, -104.5150), LatLngPoint(41.1794, -104.0720))
        ),
        CorridorReference(
            id = "I80_MM401_402",
            route = RoadRoute.I80,
            routeLabel = "I-80",
            fromLocation = "Pine Bluffs",
            toLocation = "Granica NE (Nebraska)",
            mileStart = 401.0,
            mileEnd = 402.8,
            defaultMaxMph = 80,
            keywords = listOf("pine bluffs", "nebraska", "nebraska state line", "exit 401"),
            geometry = listOf(LatLngPoint(41.1794, -104.0720), LatLngPoint(41.1798, -104.0530))
        )
    )

    val i25Segments: List<CorridorReference> = listOf(
        CorridorReference(
            id = "I25_MM0_21",
            route = RoadRoute.I25,
            routeLabel = "I-25",
            fromLocation = "Granica CO",
            toLocation = "Cheyenne (Zjazd 16 / Horse Creek)",
            mileStart = 0.0,
            mileEnd = 21.0,
            defaultMaxMph = 75,
            keywords = listOf("colorado", "cheyenne", "exit 2", "exit 7", "exit 9", "exit 16", "horse creek"),
            geometry = listOf(LatLngPoint(40.9985, -104.8550), LatLngPoint(41.2150, -104.8280))
        ),
        CorridorReference(
            id = "I25_MM21_66",
            route = RoadRoute.I25,
            routeLabel = "I-25",
            fromLocation = "Cheyenne Płn.",
            toLocation = "Chugwater (Zjazd 54 / Bordeaux)",
            mileStart = 21.0,
            mileEnd = 66.0,
            defaultMaxMph = 80,
            keywords = listOf("whitaker", "chugwater", "bordeaux", "exit 34", "exit 54", "exit 65"),
            geometry = listOf(LatLngPoint(41.2150, -104.8280), LatLngPoint(41.8820, -104.8650))
        ),
        CorridorReference(
            id = "I25_MM66_126",
            route = RoadRoute.I25,
            routeLabel = "I-25",
            fromLocation = "Wheatland",
            toLocation = "Douglas",
            mileStart = 66.0,
            mileEnd = 126.0,
            defaultMaxMph = 80,
            keywords = listOf("wheatland", "glendo", "orpha", "douglas", "exit 78", "exit 80", "exit 111", "exit 126"),
            geometry = listOf(LatLngPoint(41.8820, -104.8650), LatLngPoint(42.5010, -105.0250), LatLngPoint(42.7594, -105.3822))
        ),
        CorridorReference(
            id = "I25_MM126_186",
            route = RoadRoute.I25,
            routeLabel = "I-25",
            fromLocation = "Douglas / Glenrock",
            toLocation = "Casper",
            mileStart = 126.0,
            mileEnd = 186.0,
            defaultMaxMph = 80,
            keywords = listOf("glenrock", "casper", "evansville", "exit 140", "exit 160", "exit 185"),
            geometry = listOf(LatLngPoint(42.7594, -105.3822), LatLngPoint(42.8614, -105.8710), LatLngPoint(42.8501, -106.3252))
        ),
        CorridorReference(
            id = "I25_MM186_254",
            route = RoadRoute.I25,
            routeLabel = "I-25",
            fromLocation = "Casper",
            toLocation = "Kaycee",
            mileStart = 186.0,
            mileEnd = 254.0,
            defaultMaxMph = 80,
            keywords = listOf("midwest", "tisdale", "kaycee", "barnum", "exit 227", "exit 254"),
            geometry = listOf(LatLngPoint(42.8501, -106.3252), LatLngPoint(43.4110, -106.2780), LatLngPoint(43.7105, -106.6380))
        ),
        CorridorReference(
            id = "I25_MM254_300",
            route = RoadRoute.I25,
            routeLabel = "I-25",
            fromLocation = "Kaycee",
            toLocation = "Buffalo (Węzeł I-90)",
            mileStart = 254.0,
            mileEnd = 300.0,
            defaultMaxMph = 80,
            keywords = listOf("buffalo", "crazy woman", "trabing", "exit 280", "exit 298", "exit 300"),
            geometry = listOf(LatLngPoint(43.7105, -106.6380), LatLngPoint(44.3483, -106.6989))
        )
    )

    val i90Segments: List<CorridorReference> = listOf(
        CorridorReference(
            id = "I90_MM0_56",
            route = RoadRoute.I90,
            routeLabel = "I-90",
            fromLocation = "Granica MT / Sheridan",
            toLocation = "Buffalo",
            mileStart = 0.0,
            mileEnd = 56.0,
            defaultMaxMph = 80,
            keywords = listOf("montana", "ranchester", "sheridan", "piney creek", "buffalo", "exit 9", "exit 23", "exit 56"),
            geometry = listOf(LatLngPoint(44.9970, -107.3720), LatLngPoint(44.7972, -106.9562), LatLngPoint(44.3483, -106.6989))
        ),
        CorridorReference(
            id = "I90_MM56_126",
            route = RoadRoute.I90,
            routeLabel = "I-90",
            fromLocation = "Buffalo",
            toLocation = "Gillette",
            mileStart = 56.0,
            mileEnd = 126.0,
            defaultMaxMph = 80,
            keywords = listOf("powder river", "gillette", "spotted horse", "exit 58", "exit 91", "exit 124"),
            geometry = listOf(LatLngPoint(44.3483, -106.6989), LatLngPoint(44.3420, -106.1100), LatLngPoint(44.2911, -105.5022))
        ),
        CorridorReference(
            id = "I90_MM126_208",
            route = RoadRoute.I90,
            routeLabel = "I-90",
            fromLocation = "Gillette / Moorcroft",
            toLocation = "Sundance / Granica SD",
            mileStart = 126.0,
            mileEnd = 208.0,
            defaultMaxMph = 80,
            keywords = listOf("moorcroft", "pine haven", "sundance", "beulah", "south dakota", "exit 153", "exit 185", "exit 205"),
            geometry = listOf(LatLngPoint(44.2911, -105.5022), LatLngPoint(44.2650, -104.9500), LatLngPoint(44.4064, -104.3758), LatLngPoint(44.5440, -104.0580))
        )
    )

    val otherSegments: List<CorridorReference> = listOf(
        CorridorReference(
            id = "US30_MM0_90",
            route = RoadRoute.OTHER,
            routeLabel = "US-30",
            fromLocation = "Cokeville / Kemmerer",
            toLocation = "Little America (Węzeł I-80)",
            mileStart = 0.0,
            mileEnd = 90.0,
            defaultMaxMph = 70,
            keywords = listOf("us30", "us-30", "cokeville", "kemmerer", "sage", "opal"),
            geometry = listOf(LatLngPoint(42.0816, -110.9557), LatLngPoint(41.7924, -110.5385), LatLngPoint(41.5450, -109.8580))
        ),
        CorridorReference(
            id = "US287_MM0_120",
            route = RoadRoute.OTHER,
            routeLabel = "US-287",
            fromLocation = "Rawlins / Muddy Gap",
            toLocation = "Lander",
            mileStart = 0.0,
            mileEnd = 120.0,
            defaultMaxMph = 70,
            keywords = listOf("us287", "us-287", "muddy gap", "jeffrey city", "sweetwater", "lander"),
            geometry = listOf(LatLngPoint(41.7911, -107.2387), LatLngPoint(42.3620, -107.4540), LatLngPoint(42.8330, -108.7307))
        ),
        CorridorReference(
            id = "WY28_MM0_96",
            route = RoadRoute.OTHER,
            routeLabel = "WY-28",
            fromLocation = "Farson",
            toLocation = "South Pass / Lander",
            mileStart = 0.0,
            mileEnd = 96.0,
            defaultMaxMph = 65,
            keywords = listOf("wy28", "wy-28", "wyo 28", "south pass", "farson", "red canyon"),
            geometry = listOf(LatLngPoint(42.1072, -109.4501), LatLngPoint(42.5020, -108.7820), LatLngPoint(42.8330, -108.7307))
        )
    )

    fun segmentsForRoute(route: RoadRoute): List<CorridorReference> = when (route) {
        RoadRoute.I80 -> i80Segments
        RoadRoute.I25 -> i25Segments
        RoadRoute.I90 -> i90Segments
        RoadRoute.OTHER -> otherSegments
    }
}
