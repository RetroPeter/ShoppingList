import unittest

import run


class BuildEnv(unittest.TestCase):
    def test_defaults_match_docker(self):
        env = run.build_env({})
        self.assertEqual(env["SHOPPINGLIST_PRIVACY"], "off")
        self.assertEqual(env["SHOPPINGLIST_DB"], "/data/shoppinglist.db")
        self.assertNotIn("SHOPPINGLIST_OPERATOR", env)

    def test_options_become_variables(self):
        env = run.build_env({
            "privacy_notice": True, "operator": " Pat ", "contact": "pat@example.org",
            "api_url": "https://list.example.org", "share_url": "",
            "forwarded_allow_ips": "10.0.0.0/8",
        })
        self.assertEqual(env["SHOPPINGLIST_PRIVACY"], "on")
        self.assertEqual(env["SHOPPINGLIST_OPERATOR"], "Pat")
        self.assertEqual(env["SHOPPINGLIST_API_URL"], "https://list.example.org")
        self.assertNotIn("SHOPPINGLIST_SHARE_URL", env)
        self.assertEqual(env["FORWARDED_ALLOW_IPS"], "10.0.0.0/8")

    def test_extra_environment(self):
        env = run.build_env({"extra_environment": ["SHOPPINGLIST_CLEANUP_IDLE_DAYS=0", "SHOPPINGLIST_BUNDLE_DAYS = 3"]})
        self.assertEqual(env["SHOPPINGLIST_CLEANUP_IDLE_DAYS"], "0")
        self.assertEqual(env["SHOPPINGLIST_BUNDLE_DAYS"], "3")

    def test_extra_environment_rejects_foreign_names(self):
        for bad in ("PATH=/x", "SHOPPINGLIST_", "nothing"):
            with self.assertRaises(SystemExit):
                run.build_env({"extra_environment": [bad]})


if __name__ == "__main__":
    unittest.main()
