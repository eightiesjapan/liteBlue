liteBlue - per-system RetroArch settings applied by the installer.
Each file here is merged into the file with the same name in RetroArch's config folder
(/sdcard/RetroArch/config): only these keys are replaced or added, the rest is kept.
  <Core>/<Core>.opt = core options (Quick Menu > Core Options)
  <Core>/<Core>.cfg = core override (Quick Menu > Overrides > Save Core Overrides)
  remaps/<Core>/<Core>.rmp = controller remap (Quick Menu > Controls > Save Core Remap File),
                             copied into RetroArch's remap folder (/sdcard/RetroArch/config/remaps)
Format is RetroArch's own: key = "value". Lines starting with # are ignored.
