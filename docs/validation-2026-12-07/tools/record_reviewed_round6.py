"""Incrementally record reviewed Round6 evidence through device batch 17.

No ADB/Gradle/source mutations. Default verifies and previews; --apply writes only
matrix.json, matrix.md, README.md, evidence-index-round6.md. Historical runs remain.
"""
from __future__ import annotations

import argparse
from collections import Counter
from copy import deepcopy
from datetime import datetime
import hashlib
import json
from pathlib import Path
import re
import tarfile
import xml.etree.ElementTree as ET
import zipfile

import record_reviewed_device_round5 as old

ROOT, DOC, BASE, LOG = old.ROOT, old.DOC, old.BASE, old.LOG
REVIEW = 'reviewed-round6-through-device17-v1'
CUTOFF = '2026-12-07T03:40:32.301162+00:00'
LOCAL = '2026-12-07 11:40:32（Asia/Shanghai，UTC+08:00）'
APP = 'e5f4d572c58c4233d604ef9ee3b566f906b1dc26a0aa73742086dee8267545d6'
TEST = '01ea6933136488da0a3d91af718633a9740618fab479e0b3081098e8cf568e3e'
OPTIONS = '8d7e13d841b5baa771bd3c6fa15407e8c9b4f337c23c231afc806ab07208121d'
EXT_TEST = '282d8bd942d86fe31d967deb80076312dc048f061d529f65579d2be0c92e8019'
FIXED, HOST, RED = old.FIXED, old.HOST_FIXED, old.DEVICE_RED
rel, text, load, digest = old.rel, old.text, old.load, old.input_hash
append, upsert, matches, link = old.append_once, old.upsert, old.matches, old.md_link
INPUTS, BATCHES = old.INPUTS, old.BATCHES
SOURCES, ARCHIVES = {}, []
START, END = '<!-- ROUND6-REVIEW-START -->', '<!-- ROUND6-REVIEW-END -->'

# REGISTRATION_BODY
