import unittest
from unittest.mock import patch

import compare


class WarmUpTest(unittest.TestCase):
    focus = '  mCurrentFocus=Window{6b9937e u0 Application Not Responding: com.google.android.apps.nexuslauncher}'

    def test_restarts_only_launcher_before_collecting_samples(self):
        with patch.object(compare, 'measure', side_effect=[RuntimeError('warm-up'), {}]) as measure, \
             patch.object(compare, 'adb', return_value=self.focus) as adb:
            compare.warm_up_login()
            self.assertEqual(measure.call_count, 2)
            self.assertEqual(adb.call_args_list[1].args,
                             ('shell', 'am', 'force-stop', 'com.google.android.apps.nexuslauncher'))

    def test_unrelated_focus_and_app_anr_still_fail(self):
        for activity in (self.focus.replace('nexuslauncher', 'otherapp'),
                         self.focus.replace('mCurrentFocus', 'mLastFocus'),
                         self.focus.replace('com.google.android.apps.nexuslauncher', 'au.datacube.app')):
            with self.subTest(activity=activity), patch.object(compare, 'measure', side_effect=RuntimeError('warm-up')), \
                 patch.object(compare, 'adb', return_value=activity) as adb:
                with self.assertRaisesRegex(RuntimeError, 'warm-up'):
                    compare.warm_up_login()
                self.assertEqual(adb.call_count, 1)

    def test_persistent_launcher_failure_surfaces_after_one_retry(self):
        with patch.object(compare, 'measure', side_effect=RuntimeError('warm-up')) as measure, \
             patch.object(compare, 'adb', return_value=self.focus):
            with self.assertRaisesRegex(RuntimeError, 'warm-up'):
                compare.warm_up_login()
            self.assertEqual(measure.call_count, 2)
