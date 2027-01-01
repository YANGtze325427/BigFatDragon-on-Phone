import unittest
from unittest.mock import patch
from pet_phone_probe import windows, aggregate
from bridge import Phone


class PrivatePhoneProbeTest(unittest.TestCase):
    def test_overlay_presence_is_distinct_from_service_and_activity(self):
        text = """  Window #4 Window{a3 u0 手机大肥龙}:
    mAttrs={ty=ACCESSIBILITY_OVERLAY}
    mHasSurface=true isVisible=true
  Window #5 Window{a4 u0 大肥龙接触效果}:
    mAttrs={type=2032}
    mHasSurface=false isVisible=false
  Window #6 Window{a5 u0 cn.dafeilong.bridge/.MainActivity}:
    mHasSurface=true
"""
        found=windows(text)
        self.assertEqual([dict(overlay=True,surface=True,visible=True)],found["dragon"])
        self.assertEqual([dict(overlay=True,surface=False,visible=False)],found["patch"])
        self.assertFalse(windows("cn.dafeilong.bridge/.Bridge foreground")["dragon"])
        self.assertIsNone(windows("  Window #4 Window{a3 u0 手机大肥龙}:\n")["dragon"][0]["surface"])

    def test_performance_metrics_missing_never_mean_zero(self):
        raw=aggregate("TOTAL PSS: 56000 TOTAL RSS: 98000\n Views: 47 ViewRootImpl: 2",
                      "Total frames rendered: 25\nJanky frames: 5\n95th percentile: 39ms",
                      "USB powered: false\nlevel: 58\n Charge counter: 1822000",
                      "  2.8% 125/cn.dafeilong.bridge: 1% user")
        self.assertEqual(2.8,raw["cpuSamplePct"])
        self.assertEqual(56000,raw["pssKiB"])
        self.assertEqual(98000,raw["rssKiB"])
        self.assertEqual(2,raw["roots"])
        self.assertEqual(5,raw["janky"])
        self.assertEqual(39,raw["p95ms"])
        self.assertEqual(1822000,raw["deviceChargeCounter"])
        self.assertTrue(all(x is None for x in aggregate("","","","").values()))

    def test_lost_response_is_unknown_and_never_replays_a_command(self):
        phone=Phone("https://relay.test","a"*64)
        for name in ["tap","petAck","petReports","status"]:
            with patch.object(phone.http,"open",side_effect=TimeoutError) as transport:
                r=phone.call(name)
                self.assertFalse(r["ok"])
                self.assertEqual("RESULT_UNKNOWN",r["error"])
                self.assertEqual(1,transport.call_count)
                if name in ("petReports","status"):
                    self.assertEqual(20,transport.call_args.kwargs["timeout"])
