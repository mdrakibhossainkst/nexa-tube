# dmgbuild settings for the NexaTube Mac DMG (1.0.5).
# dmgbuild writes the Finder layout (.DS_Store: background picture, icon size, icon positions,
# window size) DIRECTLY into the disk image. 1.0.4 relied on Finder/AppleScript styling, which
# does not run on the headless GitHub Mac runner, so its DMG had no .DS_Store and no background.
# Used as:  dmgbuild -s tools/dmg_settings.py -D app=<NexaTube.app> -D bg=<background.tiff> "NexaTube" out.dmg
import os

app = defines["app"]          # noqa: F821  (dmgbuild injects `defines`)
bg = defines["bg"]            # noqa: F821
appname = os.path.basename(app)

format = "UDZO"
filesystem = "HFS+"
size = None
files = [app]
symlinks = {"Applications": "/Applications"}
icon = os.path.join(app, "Contents", "Resources", "icon.icns")
if not os.path.exists(icon):
    icon = None

# same numbers as tools/make_dmg_background.py: 660x420 window, 128 px icons,
# app centre (170,200), Applications centre (490,200)
background = bg
window_rect = ((200, 140), (660, 420))
default_view = "icon-view"
show_status_bar = False
show_tab_view = False
show_toolbar = False
show_pathbar = False
show_sidebar = False
icon_size = 128
text_size = 13
label_pos = "bottom"
arrange_by = None
icon_locations = {appname: (170, 200), "Applications": (490, 200)}
hide_extensions = [appname]
