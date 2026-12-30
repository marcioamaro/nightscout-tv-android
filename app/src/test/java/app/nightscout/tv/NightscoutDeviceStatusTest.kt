package app.nightscout.tv

import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class NightscoutDeviceStatusTest {
    private val now = 1_800_000_000_000L
    private val t = now - 60_000
    private fun parse(json: String) = NightscoutDeviceStatus.parse(JSONArray(json), now)

    @Test fun interleavedRecordsKeepIndependentFields() {
        val parsed = parse("""[
          {"date":${t+10},"device":"phone","uploader":{"battery":52,"type":"PHONE"}},
          {"date":$t,"device":"aaps","openaps":{"iob":{"iob":1.25,"timestamp":$t},
            "suggested":{"COB":12.5,"eventualBG":144,"timestamp":$t}},
            "pump":{"clock":$t,"battery":{"percent":80},"reservoir":32.5,
              "status":{"status":"normal","suspended":false}}},
          {"date":${t+20},"device":"bridge","uploader":{"battery":99,"type":"BRIDGE"}}
        ]""")
        assertEquals(1.25, parsed.controllerIob!!.value, 0.0)
        assertEquals(12.5, parsed.cob!!.value, 0.0)
        assertEquals(52.0, parsed.uploaderBattery!!.value.amount, 0.0)
        assertEquals(t+10, parsed.uploaderBattery.timestamp)
        assertEquals(t, parsed.controllerIob.timestamp)
        assertEquals(80.0, parsed.pumpBattery!!.value.amount, 0.0)
        assertEquals(32.5, parsed.reservoir!!.value.amount!!, 0.0)
        assertEquals("running", parsed.pumpState!!.value)
        assertEquals(144.0, parsed.forecast!!.value, 0.0)
    }

    @Test fun loopAndPumpFormatsPreserveZero() {
        val parsed = parse("""[{"date":$t,"loop":{"timestamp":$t,"iob":{"iob":0},
            "cob":{"cob":"0"},"predicted":{"startDate":$t,"values":[120,110,100]}},
            "pump":{"iob":{"bolusiob":0},"reservoir":0,"battery":{"percent":0},
            "status":{"suspended":true}},"uploaderBattery":0}]""")
        assertEquals(0.0, parsed.controllerIob!!.value, 0.0)
        assertEquals(0.0, parsed.cob!!.value, 0.0)
        assertEquals(0.0, parsed.pumpBolusIob!!.value, 0.0)
        assertEquals(0.0, parsed.reservoir!!.value.amount!!, 0.0)
        assertEquals(0.0, parsed.pumpBattery!!.value.amount, 0.0)
        assertEquals(0.0, parsed.uploaderBattery!!.value.amount, 0.0)
        assertEquals("suspended", parsed.pumpState!!.value)
        assertEquals(100.0, parsed.forecast!!.value, 0.0)
    }

    @Test fun openApsArrayAndNewestSuggestedWin() {
        val parsed = parse("""[{"date":$t,"openaps":{"iob":[{"iob":-0.125,"time":$t},{"iob":9}],
            "enacted":{"COB":11,"eventualBG":170,"timestamp":${t-5000}},
            "suggested":{"COB":"2.5","eventualBG":115,"timestamp":$t}}}]""")
        assertEquals(-0.125, parsed.controllerIob!!.value, 0.0)
        assertEquals(2.5, parsed.cob!!.value, 0.0)
        assertEquals(115.0, parsed.forecast!!.value, 0.0)
    }

    @Test fun unknownNumbersAreNotDiscoveredRecursively() {
        val parsed = parse("""[{"date":$t,"other":{"iob":12,"COB":50},
             "openaps":{"iob":{"activity":0.02},"suggested":{"COB":"not numeric"}},
             "pump":{"extended":{"percent":88},"iob":{"bolusiob":-1},"status":{"suspended":false}},
             "uploader":{"battery":"50 days (voltage: 285/275)","type":"DEXCOM_TRANSMITTER"}}]""")
        assertNull(parsed.controllerIob)
        assertNull(parsed.cob)
        assertNull(parsed.pumpBattery)
        assertNull(parsed.pumpBolusIob)
        assertNull(parsed.uploaderBattery)
        assertEquals("not suspended", parsed.pumpState!!.value)
    }

    @Test fun distinguishVoltsAndReservoirOverride() {
        val parsed = parse("""[{"date":$t,"pump":{"battery":{"voltage":1.35},"reservoir_display_override":"50+ U"},
            "uploader":{"batteryVoltage":3783}}]""")
        assertEquals("V", parsed.pumpBattery!!.value.unit)
        assertEquals(1.35, parsed.pumpBattery.value.amount, 0.0)
        assertEquals("50+ U", parsed.reservoir!!.value.display)
        assertEquals(3.783, parsed.uploaderBattery!!.value.amount, 0.0)
    }

    @Test fun freshnessIsPerFieldAndSparseRefreshDoesNotErase() {
        val old = parse("""[{"date":${now-11*60_000},"loop":{"timestamp":${now-11*60_000},
            "iob":{"iob":1},"cob":{"cob":2}}}]""")
        val fresh = parse("""[{"date":$t,"uploader":{"battery":60}}]""")
        val merged = old.merge(fresh)
        assertNotNull(merged.controllerIob!!.fresh(now, 30))
        assertNull(merged.cob!!.fresh(now, 10))
        assertEquals(60.0, merged.uploaderBattery!!.value.amount, 0.0)
        assertNull(old.merge(DeviceMetrics()).cob!!.fresh(now, 10))
    }

    @Test fun basalRequiresConfirmedUnexpiredDeliveryAndCancellationWins() {
        val active = parse("""[{"date":$t,"openaps":{"enacted":{"received":true,
            "rate":0.125,"duration":30,"timestamp":$t},"suggested":{"rate":99,"duration":60}}}]""")
        assertEquals(0.125, active.activeTempBasal(now)!!.value.rate, 0.0)
        assertNull(active.activeTempBasal(now+30*60_000))
        val cancellation = parse("""[{"date":${t+1000},"openaps":{"enacted":{"recieved":true,
            "rate":0,"duration":0,"timestamp":${t+1000}}}}]""")
        assertNull(active.merge(cancellation).activeTempBasal(now))
        assertNull(parse("""[{"date":$t,"loop":{"recommendedTempBasal":{"rate":2,"duration":30}}}]""").tempBasal)
    }

    @Test fun badTimestampsAreNotRefreshedByUploadTime() {
        val parsed = parse("""[{"date":$t,"loop":{"timestamp":$t,"iob":{"iob":1,"timestamp":"bad"},
           "cob":{"cob":4,"timestamp":${now+60_000}}}}]""")
        assertNull(parsed.controllerIob)
        assertNull(parsed.cob)
        assertEquals(t, parsed.lastLoop!!.timestamp)
        assertNull(NightscoutDeviceStatus.number("NaN"))
        assertNull(NightscoutDeviceStatus.number("2 U"))
        assertNull(NightscoutDeviceStatus.number(true))
        assertEquals(t, NightscoutDeviceStatus.timestamp(t/1000))
    }
}
