package com.pocketpcx.desktop.storage;

import android.content.Context;
import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;
import java.util.ArrayList;
import java.util.List;

/** Rootless USB Host detector for external USB storage and optical drives (ATAPI/SCSI MMC). */
public final class UsbOpticalManager {
    private static final int SUBCLASS_ATAPI_MMC = 0x02;
    private static final int SUBCLASS_SFF_8070I = 0x05;
    private static final int SUBCLASS_SCSI = 0x06;
    private static final int PROTOCOL_BULK_ONLY = 0x50;

    private UsbOpticalManager() {}

    public static List<String> listUsbDevices(Context ctx) {
        List<String> out = new ArrayList<>();
        UsbManager um = (UsbManager) ctx.getSystemService(Context.USB_SERVICE);
        if (um == null) return out;
        for (UsbDevice dev : um.getDeviceList().values()) {
            String role = "USB Device";
            for (int i = 0; i < dev.getInterfaceCount(); i++) {
                UsbInterface iface = dev.getInterface(i);
                if (iface.getInterfaceClass() == UsbConstants.USB_CLASS_MASS_STORAGE) {
                    int sub = iface.getInterfaceSubclass();
                    if ((sub == SUBCLASS_ATAPI_MMC || sub == SUBCLASS_SFF_8070I) && iface.getInterfaceProtocol() == PROTOCOL_BULK_ONLY) {
                        role = "USB Optical (CD/DVD/BD)";
                    } else if (sub == SUBCLASS_SCSI) {
                        role = "USB Mass Storage / SCSI";
                    } else {
                        role = "USB Mass Storage";
                    }
                    break;
                } else if (iface.getInterfaceClass() == UsbConstants.USB_CLASS_HID) {
                    role = "USB HID (Keyboard/Mouse)";
                }
            }
            boolean perm = um.hasPermission(dev);
            out.add(String.format("%s — %04x:%04x %s [%s]",
                    role, dev.getVendorId(), dev.getProductId(),
                    dev.getProductName() != null ? dev.getProductName() : "",
                    perm ? "Granted" : "Needs permission"));
        }
        return out;
    }
}
