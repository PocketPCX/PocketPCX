# PocketPC X Input Mapping Reference

- **Mode B (RFB 3.8 / VNC)**: Touch maps proportionally from Android `SurfaceView` coordinates to guest framebuffer (`guestW x guestH`). Special keys transmit standard X11 keysyms (`ESC=0xff1b`, `TAB=0xff09`, `CTRL=0xffe3`, `ALT=0xffe9`, `WIN=0xffeb`, `ENTER=0xff0d`, arrows `0xff51..0xff54`, `DEL=0xffff`).
- **Mode A (PocketNT)**: Hardware keyboards, Bluetooth/USB mice, soft keys, and gamepads integrate via `engine/pocketnt/` input path and `POCKETNT_INPUT` event stream.
