import json
import unittest
from backup_legacy import backup


class LegacyExportTest(unittest.TestCase):
    def test_excludes_credentials_cached_status_and_service_state(self):
        files = {
            "shared_prefs/goodmiles_companion.xml": b'''<map>
              <string name="cabin_url">secret</string><string name="recent_urls">secret</string>
              <boolean name="night_watch_on" value="true"/><float name="diesel_price_thb" value="36.2"/>
              <string name="trip_queue">[{"name":"Pai"}]</string></map>''',
            "files/last-cabin-status.json": b'{"private":"secret"}',
            "files/trip-plan.json": b'{"stops":[],"_phoneDirty":true}',
        }
        data = backup(files.get)
        self.assertNotIn(b"secret", data)
        body = json.loads(json.loads(data)["payload"])
        self.assertEqual(body["settings"], {"diesel_price_thb": 36.2})
        self.assertIn("Pai", body["files"]["trip-queue.json"])
        self.assertTrue(json.loads(body["files"]["trip-plan.json"])["_phoneDirty"])

    def test_no_empty_or_partial_export_on_corruption(self):
        for files in ({}, {"files/ble-devices.json": b"["}, {"shared_prefs/camp_insights.xml": b"<"}):
            with self.assertRaises((ValueError, SyntaxError)):
                backup(files.get)
