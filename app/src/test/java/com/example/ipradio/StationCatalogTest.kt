package com.example.ipradio

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.UUID

class StationCatalogTest {
    @get:Rule
    val directory = TemporaryFolder()

    @Test
    fun stationNamesUseFlagsOnPhoneAndCountryCodesInCar() {
        val station = defaultStations.first { it.id == "rainbow-89" }
        assertEquals("89 Rainbow 🇬🇷", station.displayName())
        assertEquals("89 Rainbow (GR)", station.displayName(forAndroidAuto = true))
    }

    @Test
    fun playbackSubtitleUsesShortNameAndArtistOnOneLine() {
        val station = defaultStations.first { it.id == "radio-paradise-rock" }

        assertEquals("RP Rock · Depeche Mode", station.androidAutoPlaybackSubtitle("Depeche Mode"))
        assertEquals("RP Rock", station.androidAutoPlaybackSubtitle(" "))
        assertEquals("Depeche Mode", station.androidAutoPlaybackSubtitle("Depeche Mode", logoShown = true))
        assertEquals("RP Rock", station.androidAutoPlaybackSubtitle(null, logoShown = true))
    }

    @Test
    fun oldCatalogUsesBuiltInOrDerivedShortNames() {
        val file = storeFile()
        file.writeText("""[
            {"id":"radio-paradise-main","name":"Radio Paradise Main Mix","url":"https://example.org/main","image":"","infoDataUrl":""},
            {"id":"custom","name":"My Custom Radio Station","url":"https://example.org/custom","image":"","infoDataUrl":""}
        ]""")

        val stations = StationCatalog(file).allStations.value
        assertEquals("RP Main", stations.first { it.id == "radio-paradise-main" }.shortName)
        assertEquals("My Custom Radio", stations.first { it.id == "custom" }.shortName)
    }

    @Test
    fun savedOldDefaultShortNamesFollowNewDefaults() {
        val file = storeFile()
        file.writeText("""[
            {"id":"radio-paradise-main","name":"Radio Paradise Main Mix","shortName":"Paradise Main","url":"https://example.org/main","image":"","infoDataUrl":""},
            {"id":"radio-antena","name":"Радио Антена","shortName":"Радио Антена","url":"https://example.org/antena","image":"","infoDataUrl":""},
            {"id":"radio-energy","name":"Radio ENERGY","shortName":"My Energy","url":"https://example.org/energy","image":"","infoDataUrl":""}
        ]""")

        val stations = StationCatalog(file).allStations.value
        assertEquals("RP Main", stations.first { it.id == "radio-paradise-main" }.shortName)
        assertEquals("Антена", stations.first { it.id == "radio-antena" }.shortName)
        assertEquals("My Energy", stations.first { it.id == "radio-energy" }.shortName)
    }

    @Test
    fun shortNameAcceptsSixteenCharactersAndSurvivesReload() = runBlocking {
        val file = storeFile()
        val catalog = StationCatalog(file)
        val url = "https://example.org/live"
        val saved = catalog.save(null, "Custom station", url, "", "",
            shortName = " 1234567890123456 ").getOrThrow()

        assertTrue(catalog.save(saved.id, saved.name, url, "", "",
            shortName = "12345678901234567").isFailure)
        assertEquals("1234567890123456", StationCatalog(file).allStations.value.last().shortName)
    }

    @Test
    fun seedsAllStationsInPlaybackOrder() {
        val stations = StationCatalog(storeFile()).stations.value
        assertEquals(
            listOf("ZRock", "1Rock", "Darik", "FM+", "Magic FM", "Tangra Mega Rock",
                "RockFM", "Cadena100", "SoftRockRadio.net", "Melody", "Радио Антена", "bTV Radio",
                "Radio 1", "Radio ENERGY", "Radio Paradise Rock Mix", "FluxFM", "Radio Swiss Pop",
                "Choice Classic Rock", "Radio Paradise Main Mix", "Muzaica Radio",
                "89 Rainbow", "Rainbow Alternative", "Rainbow Pop"),
            stations.map { it.name }
        )
        assertEquals(stations.size, stations.map { it.id }.toSet().size)
        assertEquals(stations, StationCatalog(storeFile()).stations.value)
    }

    @Test
    fun savedCatalogGainsTheSixNewStationsWithoutChangingExistingEdits() {
        val file = storeFile()
        file.writeText("""[{"id":"zrock","name":"My Rock","url":"https://example.org/rock","image":"","infoDataUrl":""}]""")

        val stations = StationCatalog(file).allStations.value

        assertEquals("My Rock", stations.first().name)
        assertEquals(
            setOf("choice-classic-rock", "radio-paradise-main", "muzaica-radio",
                "rainbow-89", "rainbow-alternative", "rainbow-pop"),
            stations.takeLast(6).map { it.id }.toSet()
        )
        assertTrue(stations.all { it.countryCode != null })
    }

    @Test
    fun renamePreservesIdentityAndMetadataFormatThroughReload() = runBlocking {
        val file = storeFile()
        val catalog = StationCatalog(file)
        val magic = catalog.stations.value.first { it.name == "Magic FM" }
        val edited = catalog.save(
            magic.id, "  1Rock  ", " https://example.org/stream ", " ", magic.infoDataUrl
        ).getOrThrow()

        assertEquals(magic.id, edited.id)
        assertEquals("1Rock", edited.name)
        assertEquals("https://example.org/stream", edited.url)
        assertEquals("", edited.image)
        assertEquals(MetadataFormat.MAGIC, edited.metadataFormat)
        assertEquals(magic.logo, edited.logo)
        val reloaded = StationCatalog(file).stations.value
        assertEquals(catalog.stations.value, reloaded)
        assertEquals(2, reloaded.count { it.name == "1Rock" })
        assertEquals(edited, reloaded.first { it.id == magic.id })
    }

    @Test
    fun stationGainIsIndependentAndSurvivesReload() = runBlocking {
        val file = storeFile()
        val catalog = StationCatalog(file)
        val quiet = catalog.stations.value.first()
        val other = catalog.stations.value[1]

        catalog.save(quiet.id, quiet.name, quiet.url, quiet.image, quiet.infoDataUrl,
            quiet.enabled, 6).getOrThrow()

        val reloaded = StationCatalog(file).stations.value
        assertEquals(6, reloaded.first { it.id == quiet.id }.gainDb)
        assertEquals(0, reloaded.first { it.id == other.id }.gainDb)
    }

    @Test
    fun oldCatalogDefaultsGainToZeroAndRejectsOutOfRangeGain() = runBlocking {
        val file = storeFile()
        file.writeText("""[{"id":"zrock","name":"ZRock","url":"https://example.org/rock","image":"","infoDataUrl":""}]""")
        val catalog = StationCatalog(file)
        val original = catalog.stations.value.first()

        assertEquals(0, original.gainDb)
        assertTrue(catalog.save(original.id, original.name, original.url, original.image,
            original.infoDataUrl, original.enabled, 13).isFailure)
        assertEquals(original, catalog.stations.value.first())
    }

    @Test
    fun concurrentAddsKeepBothStationsAndAssignDistinctIds() = runBlocking {
        val file = storeFile()
        val catalog = StationCatalog(file)
        val initialCount = catalog.stations.value.size
        val (first, second) = listOf("http://example.org/live", "rtsp://example.org/live").map { url ->
            async { catalog.save(null, "RockFM", url, "", "").getOrThrow() }
        }.awaitAll()

        UUID.fromString(first.id)
        UUID.fromString(second.id)
        assertNotEquals(first.id, second.id)
        assertNull(first.metadataFormat)
        assertEquals(0, first.logo)
        val reloaded = StationCatalog(file).stations.value
        assertEquals(initialCount + 2, reloaded.size)
        assertTrue(reloaded.containsAll(listOf(first, second)))
    }

    @Test
    fun movingACustomStationPersistsItsOrderForPlaybackNavigation() = runBlocking {
        val file = storeFile()
        val catalog = StationCatalog(file)
        val custom = catalog.save(null, "Custom", "https://example.org/live", "", "").getOrThrow()
        val initial = catalog.stations.value

        catalog.move(custom.id, -1).getOrThrow()

        val reloaded = StationCatalog(file).stations.value
        assertEquals(initial.dropLast(2) + listOf(custom, initial[initial.lastIndex - 1]), reloaded)
        assertEquals(reloaded, catalog.stations.value)
        assertEquals(custom, adjacentStation(reloaded, reloaded[reloaded.lastIndex - 2].id, 1))
    }

    @Test
    fun draggingAcrossSeveralStationsPersistsTheFinalOrder() = runBlocking {
        val file = storeFile()
        val catalog = StationCatalog(file)
        val initial = catalog.allStations.value
        val dragged = initial[1]

        assertTrue(catalog.move(dragged.id, 5).getOrThrow())

        val expected = initial.toMutableList().apply { add(6, removeAt(1)) }
        assertEquals(expected, catalog.allStations.value)
        assertEquals(expected, StationCatalog(file).allStations.value)
    }

    @Test
    fun failedMoveKeepsTheCurrentOrderAndCanBeRetried() = runBlocking {
        val parent = directory.newFolder()
        val file = File(parent, "stations.json")
        val catalog = StationCatalog(file)
        val initial = catalog.stations.value
        val first = initial.first()
        assertTrue(parent.delete())

        assertTrue(catalog.move(first.id, 1).isFailure)
        assertEquals(initial, catalog.stations.value)

        assertTrue(parent.mkdir())
        catalog.move(first.id, 1).getOrThrow()
        assertEquals(first, StationCatalog(file).stations.value[1])
    }

    @Test
    fun acceptsUdpAudioWithAValidPort() = runBlocking {
        val file = storeFile()
        val catalog = StationCatalog(file)
        val streamUrl = "udp://239.0.0.1:5000"
        val station = catalog.save(null, "Station", streamUrl, "", "").getOrThrow()

        assertEquals(streamUrl, StationCatalog(file).stations.value.last().url)
        assertTrue(catalog.save(station.id, station.name, "udp://239.0.0.1", "", "").isFailure)
    }

    @Test
    fun metadataUrlEnablesPlainTextForAStationWithoutABuiltInFormat() = runBlocking {
        val file = storeFile()
        val catalog = StationCatalog(file)
        val station = catalog.save(
            null, "Station", "https://example.org/live", "", "https://example.org/now"
        ).getOrThrow()

        assertEquals(MetadataFormat.PLAIN_TEXT, station.metadataFormat)
        val reloaded = StationCatalog(file)
        assertEquals(station, reloaded.stations.value.last())
        val cleared = reloaded.save(station.id, station.name, station.url, "", "").getOrThrow()
        assertNull(cleared.metadataFormat)
        assertEquals(cleared, StationCatalog(file).stations.value.last())
    }

    @Test
    fun aSavedCatalogKeepsEditsAndGainsMissingBuiltIns() = runBlocking {
        val file = storeFile()
        file.writeText("""
            [
              {"id":"zrock","name":"Renamed","url":"https://example.org/rock","image":"","infoDataUrl":""},
              {"id":"b6500960-4ab0-4dfd-8317-8f5631d47a55","name":"Custom","url":"https://example.org/custom","image":"","infoDataUrl":""}
            ]
        """.trimIndent())

        val catalog = StationCatalog(file)
        val loaded = catalog.stations.value
        assertEquals("Renamed", loaded.first { it.id == "zrock" }.name)
        assertTrue(loaded.any { it.name == "Custom" })
        assertTrue(loaded.any { it.name == "Melody" })
        assertEquals("https://live.radioantena.bg/RadioAntena", loaded.firstOrNull { it.id == "radio-antena" }?.url)
        assertEquals("https://cdn.bweb.bg/radio/btv-radio.mp3", loaded.firstOrNull { it.id == "btv-radio" }?.url)
        assertEquals(defaultStations.size + 1, loaded.size)
        assertTrue(catalog.save(null, "Another", "https://example.org/live", "", "").isSuccess)
    }

    @Test
    fun disabledBuiltInIsExcludedFromPlayableStations() {
        val file = storeFile()
        file.writeText("""[{"id":"zrock","name":"ZRock","url":"https://example.org/rock","image":"","infoDataUrl":"","enabled":false}]""")

        val stations = StationCatalog(file).stations.value

        assertEquals(defaultStations.size - 1, stations.size)
        assertTrue(stations.none { it.id == "zrock" })
        assertTrue(stations.any { it.id == "1rock" })
    }

    @Test
    fun disabledBuiltInCanBeRestoredAfterReload() = runBlocking {
        val file = storeFile()
        val catalog = StationCatalog(file)
        val original = catalog.stations.value.first { it.id == "zrock" }

        catalog.save(original.id, original.name, original.url, original.image, original.infoDataUrl, false).getOrThrow()
        assertTrue(catalog.stations.value.none { it.id == original.id })
        assertEquals(false, catalog.allStations.value.first { it.id == original.id }.enabled)

        val reloaded = StationCatalog(file)
        val disabled = reloaded.allStations.value.first { it.id == original.id }
        assertTrue(reloaded.stations.value.none { it.id == original.id })
        assertEquals(false, disabled.enabled)

        reloaded.save(disabled.id, disabled.name, disabled.url, disabled.image, disabled.infoDataUrl, true).getOrThrow()
        assertEquals(original, StationCatalog(file).stations.value.first { it.id == original.id })
    }

    @Test
    fun togglingBuiltInAndCustomStationsKeepsSectionsAndPersistsTheirOrder() = runBlocking {
        val file = storeFile()
        val catalog = StationCatalog(file)
        val first = catalog.allStations.value.first()
        val custom = catalog.save(null, "Custom", "https://example.org/live", "", "").getOrThrow()

        assertTrue(catalog.setEnabled(first.id, false).getOrThrow())
        assertEquals(first.id, catalog.allStations.value.last().id)
        assertEquals(false, catalog.allStations.value.last().enabled)
        assertTrue(catalog.setEnabled(custom.id, false).getOrThrow())
        assertEquals(listOf(first.id, custom.id), catalog.allStations.value.takeLast(2).map { it.id })

        assertTrue(catalog.setEnabled(first.id, true).getOrThrow())
        assertEquals(first.id, catalog.stations.value.last().id)
        assertEquals(custom.id, catalog.allStations.value.last().id)
        assertEquals(catalog.allStations.value, StationCatalog(file).allStations.value)
    }

    @Test
    fun oldCatalogWithDisabledStationInTheMiddleLoadsInSections() {
        val file = storeFile()
        file.writeText("""[{"id":"zrock","name":"ZRock","url":"https://example.org/rock","image":"","infoDataUrl":"","enabled":false}]""")

        val catalog = StationCatalog(file)

        assertEquals("zrock", catalog.allStations.value.last().id)
        assertTrue(catalog.allStations.value.dropLast(1).all { it.enabled })
    }

    @Test
    fun draggingCannotCrossTheEnabledBoundary() = runBlocking {
        val catalog = StationCatalog(storeFile())
        val first = catalog.allStations.value.first()
        catalog.setEnabled(first.id, false).getOrThrow()
        val before = catalog.allStations.value

        assertEquals(false, catalog.move(before[before.lastIndex - 1].id, 1).getOrThrow())
        assertEquals(false, catalog.move(first.id, -1).getOrThrow())
        assertEquals(before, catalog.allStations.value)
    }

    @Test
    fun failedToggleKeepsTheCurrentStateAndOrder() = runBlocking {
        val parent = directory.newFolder()
        val catalog = StationCatalog(File(parent, "stations.json"))
        val before = catalog.allStations.value
        assertTrue(parent.delete())

        assertTrue(catalog.setEnabled(before.first().id, false).isFailure)
        assertEquals(before, catalog.allStations.value)
    }

    @Test
    fun updatesOnlyTheRetiredRockFmStream() {
        val file = storeFile()
        val oldStream = "https://rockfm-cope.flumotion.com/chunks.m3u8"
        val savedStation = """[{"id":"rockfm","name":"My RockFM","url":"$oldStream","image":"","infoDataUrl":""}]"""
        file.writeText(savedStation)
        val updated = StationCatalog(file).stations.value.first()
        assertEquals("My RockFM", updated.name)
        assertEquals("https://rockfm-cope.flumotion.com/playlist.m3u8", updated.url)

        val customStream = "https://example.org/my-rock.m3u8"
        file.writeText(savedStation.replace(oldStream, customStream))
        assertEquals(customStream, StationCatalog(file).stations.value.first().url)
    }

    @Test
    fun updatesOnlyThePreviousDefaultRadioParadiseName() {
        val file = storeFile()
        val savedStation = """[{"id":"radio-paradise-rock","name":"Radio Paradise","url":"https://stream.radioparadise.com/rock-128","image":"","infoDataUrl":""}]"""
        file.writeText(savedStation)
        assertEquals("Radio Paradise Rock Mix", StationCatalog(file).stations.value.first().name)

        file.writeText(savedStation.replace("Radio Paradise", "My Rock Radio"))
        assertEquals("My Rock Radio", StationCatalog(file).stations.value.first().name)
    }

    @Test
    fun updatesOnlyThePreviousDefaultFmPlusStream() {
        val file = storeFile()
        val oldStream = "http://193.108.24.21:8000/fmplus?file=.mp3"
        val savedStation = """[{"id":"fmplus","name":"My FM+","url":"$oldStream","image":"","infoDataUrl":""}]"""
        file.writeText(savedStation)
        val updated = StationCatalog(file).stations.value.first()
        assertEquals("My FM+", updated.name)
        assertEquals("https://streamer2.atlantis.bg:8443/fmplusnew", updated.url)

        val customStream = "https://example.org/my-fmplus.mp3"
        file.writeText(savedStation.replace(oldStream, customStream))
        assertEquals(customStream, StationCatalog(file).stations.value.first().url)
    }

    @Test
    fun savedDefaultArtworkIsUpdatedWithoutReplacingCustomArtwork() {
        val file = storeFile()
        file.writeText("""
            [
              {"id":"fmplus","name":"FM+","url":"https://example.org/fmplus","image":"http://fmplus.net/playernew/i/logo_fmplus.png","infoDataUrl":""},
              {"id":"tangra-mega-rock","name":"Tangra Mega Rock","url":"https://example.org/tangra","image":"https://example.org/my-logo.png","infoDataUrl":""}
            ]
        """.trimIndent())

        val stations = StationCatalog(file).stations.value.associateBy(Station::id)

        assertEquals("https://radiofmplus.bg/i/logo.png", stations.getValue("fmplus").image)
        assertEquals("https://example.org/my-logo.png", stations.getValue("tangra-mega-rock").image)
    }

    @Test
    fun updatesOnlyTheBrokenDefaultOneRockMetadataUrl() {
        val file = storeFile()
        val oldUrl = "https://meta.metacast.eu/aim/?radio=radio1rock"
        val savedStation = """[{"id":"1rock","name":"1Rock","url":"http://149.13.0.81/radio1rock.ogg","image":"","infoDataUrl":"$oldUrl"}]"""
        file.writeText(savedStation)
        assertEquals("http://meta.metacast.eu/aim/?radio=radio1rock",
            StationCatalog(file).stations.value.first().infoDataUrl)

        val customUrl = "https://example.org/nowplaying"
        file.writeText(savedStation.replace(oldUrl, customUrl))
        assertEquals(customUrl, StationCatalog(file).stations.value.first().infoDataUrl)
    }

    @Test
    fun rejectsInvalidFieldsAndUnknownIdWithoutChangingTheCatalog() = runBlocking {
        val file = storeFile()
        val catalog = StationCatalog(file)
        val initial = catalog.stations.value
        val validUrl = "https://example.org/live"

        assertTrue(catalog.save(null, " \t ", validUrl, "", "").isFailure)
        listOf("", "https:///live", "https://example.org:wrong/live",
            "https://example.org:65536/live", "ftp://example.org/live", "live.m3u8",
            "https://example.org/live song").forEach { invalid ->
            assertTrue(invalid, catalog.save(null, "Station", invalid, "", "").isFailure)
        }
        assertTrue(catalog.save(null, "Station", validUrl, "file:///a", "").isFailure)
        assertTrue(catalog.save(null, "Station", validUrl, "", "rtsp://example.org/a").isFailure)
        assertTrue(catalog.save("missing", "Station", validUrl, "", "").isFailure)
        assertEquals(initial, catalog.stations.value)
        assertTrue(!file.exists())
    }

    @Test
    fun malformedCatalogRemainsIntactWhenSaving() = runBlocking {
        val file = storeFile()
        val damaged = """[{"id":"zrock","name":123}]"""
        file.writeText(damaged)
        val catalog = StationCatalog(file)
        val initial = catalog.stations.value

        assertEquals(defaultStations, initial)
        assertTrue(catalog.save(null, "Station", "https://example.org/live", "", "").isFailure)
        assertEquals(initial, catalog.stations.value)
        assertEquals(damaged, file.readText())
    }

    @Test
    fun failedWriteDoesNotPublishTheStationAndCanBeRetried() = runBlocking {
        val parent = File(directory.root, "catalog-directory").apply { mkdir() }
        val file = File(parent, "stations.json")
        val catalog = StationCatalog(file)
        val initial = catalog.stations.value
        assertTrue(parent.delete())

        assertTrue(catalog.save(null, "Station", "https://example.org/live", "", "").isFailure)
        assertEquals(initial, catalog.stations.value)

        assertTrue(parent.mkdir())
        val saved = catalog.save(null, "Station", "https://example.org/live", "", "").getOrThrow()
        assertEquals(saved, catalog.stations.value.last())
    }

    @Test
    fun navigationWrapsByIdAndHandlesAnAbsentSelection() {
        val stations = StationCatalog(storeFile()).stations.value.take(3)
        assertEquals(stations.last(), adjacentStation(stations, stations.first().id, -1))
        assertEquals(stations.first(), adjacentStation(stations, stations.last().id, 1))
        assertEquals(stations.first(), adjacentStation(stations, null, -1))
        assertEquals(stations.first(), adjacentStation(stations, "unknown", 1))
        assertEquals(stations.last(), adjacentStation(stations, stations.last().id, Int.MIN_VALUE + 2))
        assertNull(adjacentStation(emptyList(), null, 1))
    }

    private fun storeFile() = File(directory.root, "stations.json")
}
