package org.foxgirls.tenko

import org.foxgirls.tenko.data.json
import org.foxgirls.tenko.engine.Asked
import org.foxgirls.tenko.engine.Command
import org.foxgirls.tenko.engine.Device
import org.foxgirls.tenko.engine.DeviceState
import org.foxgirls.tenko.engine.QUEUE_LIMIT
import org.foxgirls.tenko.engine.Shuffle
import org.foxgirls.tenko.engine.jumpTarget
import org.foxgirls.tenko.engine.positionNow
import org.foxgirls.tenko.engine.queueWindow
import org.foxgirls.tenko.engine.remoteDevice
import org.foxgirls.tenko.engine.repeatName
import org.foxgirls.tenko.engine.repeatOf
import org.foxgirls.tenko.engine.shuffleMode
import org.foxgirls.tenko.engine.volumeOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ConnectTest {
  @Test fun positionRunsOnlyWhilePlayingUpToTheEnd() {
    val s = DeviceState(position = 10.0, duration = 60.0, playing = true)
    assertEquals(13.0, positionNow(s, 1000, 5000, 7000), 0.001)
    assertEquals(10.0, positionNow(s.copy(playing = false), 1000, 5000, 7000), 0.001)
    assertEquals(60.0, positionNow(s, 0, 0, 1_000_000), 0.001)
  }

  @Test fun aCutQueueKeepsTheCurrentSong() {
    val (ids, at) = queueWindow(List(700) { "t$it" }, 650)
    assertEquals(QUEUE_LIMIT, ids.size)
    assertEquals("t650", ids[at])
  }

  @Test fun theAskedVolumeCountsForItsDeviceOnly() {
    val tv = Device("tv", state = DeviceState(volume = 0.5))
    assertEquals(0.5, volumeOf(tv, null)!!, 0.001)
    assertEquals(0.8, volumeOf(tv, Asked("tv", 0.8, 0))!!, 0.001)
    assertEquals(0.5, volumeOf(tv, Asked("pc", 0.8, 0))!!, 0.001)
    assertNull(volumeOf(Device("tv"), Asked("tv", 0.8, 0)))
  }

  @Test fun theRemoteIsShownOnlyWhileThisPhoneIsQuiet() {
    fun device(id: String, playing: Boolean) = Device(id, state = DeviceState(songId = id, playing = playing))
    val all = listOf(device("me", true), device("idle", false), device("tv", true))
    assertEquals("tv", remoteDevice(all, "me", null, false)?.id)
    assertEquals("idle", remoteDevice(all, "me", "idle", false)?.id)
    assertNull(remoteDevice(all, "me", "idle", true))
  }

  @Test fun aJumpFindsTheSongPastRadioStationsAndChanges() {
    val ids = listOf("a", null, "b", "c", "b")
    assertEquals(3, jumpTarget(ids, 0, 2, "c"))
    assertEquals(4, jumpTarget(ids, 0, 3, "b"))
    // The queue has changed since it was reported: the nearest place with the song, if there is one.
    assertEquals(2, jumpTarget(ids, 0, 0, "b"))
    assertNull(jumpTarget(ids, 0, 1, "z"))
  }

  @Test fun aJumpCountsFromWhereTheWindowBegan() {
    val ids = List(700) { "t${it % 10}" }
    // The window around song 150 begins at 100.
    assertEquals(160, jumpTarget(ids, 150, 60, "t0"))
  }

  @Test fun shuffleOffIsSentAndAMissingOneIsNull() {
    val off = json.encodeToString(Command.serializer(), Command("shuffle", shuffle = false))
    assertEquals(false, json.decodeFromString(Command.serializer(), off).shuffle)
    val state = json.encodeToString(DeviceState.serializer(), DeviceState(shuffle = false))
    assertEquals(false, json.decodeFromString(DeviceState.serializer(), state).shuffle)
    assertNull(json.decodeFromString(Command.serializer(), """{"action":"transfer"}""").shuffle)
    assertNull(json.decodeFromString(DeviceState.serializer(), "{}").shuffle)
    assertNull(json.decodeFromString(DeviceState.serializer(), "{}").repeat)
  }

  @Test fun anotherDevicesShuffleKeepsSmartShuffle() {
    assertEquals(Shuffle.SMART, shuffleMode(true, Shuffle.SMART))
    assertEquals(Shuffle.ON, shuffleMode(true, Shuffle.OFF))
    assertEquals(Shuffle.OFF, shuffleMode(false, Shuffle.SMART))
    assertEquals(Shuffle.ON, shuffleMode(null, Shuffle.ON))
    for (mode in 0..2) assertEquals(mode, repeatOf(repeatName(mode)))
    assertNull(repeatOf(null))
  }
}
