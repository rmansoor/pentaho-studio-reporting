# Studio Reporting release notes

## Helix 1.1

### One report editor: Quick settings in .prpt files are on by default (CWBA-707)

- New › Report offers **Quick report** on every server. A Quick report is saved as a Report Designer file (`.prpt`) that
  keeps its Quick settings, so the same file opens in Quick and in Designer. See "Quick settings kept in a Report
  Designer file" in the [user guide](user-guide.md).
- New reports are no longer `.xtable` files. Existing `.xtable` files still open, and can be converted to `.prpt`.
- **For administrators:** to keep the earlier behaviour for this release, start the server with
  `-Dstudio.reporting.quickInPrpt=false`, for example in `CATALINA_OPTS`. The switch will be removed in the next
  release, together with the old Quick editor's code for creating `.xtable` files.
