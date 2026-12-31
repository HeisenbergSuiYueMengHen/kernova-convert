import json
import unittest
from pathlib import Path
from subprocess import CompletedProcess
from unittest.mock import patch
import release

class ReleaseTests(unittest.TestCase):
    def setUp(self):
        self.file=Path("VERSION")
        self.item=dict(name=self.file.name,state="uploaded",size=self.file.stat().st_size,digest="sha256:ok")
        self.draft=dict(tag_name="v0.3.1",draft=True,assets=[self.item])

    def upload(self):
        release.upload_asset("test","v0.3.1",self.file,"sha256:ok")

    def test_never_overwrite(self):
        with patch("release.cmd",return_value=json.dumps(self.draft)), patch("release.subprocess.run") as upload:
            self.upload()
            upload.assert_not_called()
        self.item["digest"]="different"
        with patch("release.cmd",return_value=json.dumps(self.draft)),self.assertRaises(ValueError):
            self.upload()

    def test_timeout_after_acceptance(self):
        initial=json.dumps(dict(self.draft,assets=[]))
        with patch("release.cmd",side_effect=[initial,json.dumps(self.draft)]), \
             patch("release.subprocess.check_output",return_value=b"fixture"), \
             patch("release.subprocess.run",return_value=CompletedProcess([],28)) as post:
            self.upload()
            post.assert_called_once()
            self.assertNotIn("fixture",str(post.call_args.args))

    def test_refuse_published(self):
        self.draft["draft"]=False
        with patch("release.cmd",return_value=json.dumps(self.draft)),self.assertRaises(ValueError):
            self.upload()

class PolicyTests(unittest.TestCase):
    def test_version(self):
        self.assertEqual(release.code('0.3.1'),30010)
        self.assertGreater(release.code('0.10.0'),release.code('0.9.999'))
        for v in ['1.0.0','0.0.0','0.3.01','0.1000.1']:
            with self.assertRaises(ValueError):
                release.code(v)
    def test_product(self):
        self.assertEqual(release.product()['package'],'com.kernova.convert')
        self.assertEqual(release.REPO.split('/')[1],'kernova-convert')
