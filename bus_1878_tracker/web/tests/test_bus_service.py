import sys
import unittest
from pathlib import Path

WEB_DIR = Path(__file__).resolve().parents[1]
if str(WEB_DIR) not in sys.path:
    sys.path.insert(0, str(WEB_DIR))

from bus_service import ROUTE_MAP, ROUTES_1878, decode_polyline, parse_route_geometry, parse_route_status


class TestBusService(unittest.TestCase):
    def test_routes_cover_full_1878_family(self) -> None:
        keys = [r.key for r in ROUTES_1878]
        self.assertEqual(
            keys,
            ["187801", "187802", "1878A1", "1878A2", "1878B1", "1878B2", "1878C1", "1878C2"],
        )

    def test_decode_polyline(self) -> None:
        # Standard Google Encoded Polyline example: "_p~iF~ps|U_ulLnnqC_mqNvxq`@"
        pts = decode_polyline("_p~iF~ps|U_ulLnnqC_mqNvxq`@")
        self.assertEqual(len(pts), 3)
        self.assertAlmostEqual(pts[0][0], 38.5, places=4)
        self.assertAlmostEqual(pts[0][1], -120.2, places=4)
        self.assertAlmostEqual(pts[2][0], 43.252, places=3)
        self.assertAlmostEqual(pts[2][1], -126.453, places=3)

    def test_parse_route_status_groups_multi_car_stops(self) -> None:
        payload = {
            "time": "15:05:20",
            "disColor": "3分,2分,1分,即將進站,進站中,動態發車",
            "stop": [
                {"sid": "301666", "addr": "臺北市玉門街"},
                {"sid": "308966", "addr": "宜蘭校舍路"},
            ],
            "data": [
                {
                    "idx": "1",
                    "sid": "301666",
                    "na": "圓山轉運站(玉門)",
                    "ena": "Yuanshan",
                    "ptime": "15:10發車",
                    "car": "",
                    "obu_id": "",
                    "lat": "25.072347",
                    "lon": "121.520435",
                    "t": "0",
                    "f": False,
                },
                {
                    "idx": "10",
                    "sid": "308966",
                    "na": "宜蘭轉運站",
                    "ena": "Yilan",
                    "ptime": "3分",
                    "car": "895-FW",
                    "obu_id": "2949458",
                    "lat": "24.751419",
                    "lon": "121.759251",
                    "t": "1",
                    "f": True,
                },
                {
                    "idx": "10",
                    "sid": "308966",
                    "na": "宜蘭轉運站",
                    "ena": "Yilan",
                    "ptime": "43分",
                    "car": "FAD-112",
                    "obu_id": "2949300",
                    "lat": "24.751419",
                    "lon": "121.759251",
                    "t": "0",
                    "f": False,
                },
            ],
            "cars": [
                {"lat": "24.768675", "lon": "121.778836", "car": "895-FW", "dir": "5", "f": True, "obu_id": "2949458"},
                {"lat": "25.055365", "lon": "121.621738", "car": "FAD-112", "dir": "6", "f": False, "obu_id": "2949300"},
            ],
        }
        parsed = parse_route_status(ROUTE_MAP["187801"], payload)
        self.assertEqual(parsed["summary_state"], "running")
        self.assertEqual(parsed["bus_count"], 2)
        self.assertEqual(len(parsed["stops"]), 2)
        yilan = parsed["stops"][1]
        self.assertEqual(yilan["name"], "宜蘭轉運站")
        self.assertTrue(yilan["is_urgent"])
        self.assertEqual(len(yilan["approaching_cars"]), 2)
        self.assertEqual(parsed["buses"][0]["next_stop"], "宜蘭轉運站")
        self.assertEqual(parsed["buses"][0]["eta"], "3分")
        self.assertTrue(parsed["buses"][0]["is_accessible"])
        self.assertTrue(parsed["buses"][0]["is_full"])

    def test_parse_unoperated_route(self) -> None:
        payload = {
            "time": "15:13:09",
            "disColor": "3分,即將進站,進站中",
            "stop": [],
            "data": [
                {"idx": "1", "sid": "1", "na": "圓山轉運站", "ptime": "今日未營運", "car": "", "lat": "25.0", "lon": "121.5"}
            ],
            "cars": [],
        }
        parsed = parse_route_status(ROUTE_MAP["1878A1"], payload)
        self.assertEqual(parsed["summary_state"], "unoperated")
        self.assertEqual(parsed["summary_text"], "今日未營運")

    def test_parse_route_geometry(self) -> None:
        payload = {
            "data": {
                "line": [{"li": "_p~iF~ps|U_ulLnnqC"}],
                "stop": [{"na": "圓山轉運站", "lat": "25.0723", "lon": "121.5204", "sid": "1", "sidx": "1"}],
            }
        }
        geom = parse_route_geometry(ROUTE_MAP["187801"], payload)
        self.assertEqual(len(geom["polylines"]), 1)
        self.assertEqual(len(geom["polylines"][0]), 2)
        self.assertEqual(len(geom["stops"]), 1)


if __name__ == "__main__":
    unittest.main()
