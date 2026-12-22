# -*- mode: python ; coding: utf-8 -*-
from PyInstaller.utils.hooks import collect_data_files

datas = []
datas += collect_data_files('tzdata')

# Exclude unused PySide6/Qt modules and bloated libraries to keep Windows portable ZIP slim
EXCLUDE_BIN_PATTERNS = (
    'opengl32sw',
    'd3dcompiler_',
    'qt6quick',
    'qt6qml',
    'qt6pdf',
    'qt6opengl',
    'qt6svg',
    'qt6virtualkeyboard',
    'qt6shadertools',
    'qt6multimedia',
    'qt6webengine',
    'qt6websockets',
    'qdirect2d',
    'qoffscreen',
    'qminimal',
    'qgif',
    'qjpeg',
    'qsvg',
    'qtiff',
    'qwebp',
    'qwbmp',
    'qicns',
    'qtga',
)

a = Analysis(
    ['bay_v2.py'],
    pathex=['.'],
    binaries=[],
    datas=datas,
    hiddenimports=['segno', 'websockets', 'cryptography', 'requests'],
    hookspath=[],
    hooksconfig={},
    runtime_hooks=[],
    excludes=[
        'PIL', 'numpy', 'tkinter', 'matplotlib', 'unittest', 'pydoc',
        'PySide6.QtQml', 'PySide6.QtQuick', 'PySide6.QtOpenGL', 'PySide6.QtSvg',
        'PySide6.QtPdf', 'PySide6.QtMultimedia', 'PySide6.QtSql', 'PySide6.QtPrintSupport',
        'PySide6.QtTest', 'PySide6.QtDesigner', 'PySide6.QtHelp', 'PySide6.QtPositioning',
    ],
    noarchive=False,
    optimize=0,
)

def _keep_entry(entry):
    name = entry[0].lower().replace('\\', '/')
    for pat in EXCLUDE_BIN_PATTERNS:
        if pat in name:
            return False
    if '/translations/' in name and not (name.endswith('_zh_cn.qm') or name.endswith('_en.qm')):
        return False
    return True

a.binaries = [b for b in a.binaries if _keep_entry(b)]
a.datas = [d for d in a.datas if _keep_entry(d)]

pyz = PYZ(a.pure)

exe = EXE(
    pyz,
    a.scripts,
    [],
    exclude_binaries=True,
    name='DayListBay',
    debug=False,
    bootloader_ignore_signals=False,
    strip=False,
    upx=True,
    console=False,
    disable_windowed_traceback=False,
    argv_emulation=False,
    target_arch=None,
    codesign_identity=None,
    entitlements_file=None,
    icon=['bay.ico'],
)
coll = COLLECT(
    exe,
    a.binaries,
    a.datas,
    strip=False,
    upx=True,
    upx_exclude=[],
    name='DayListBay',
)
