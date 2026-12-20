package com.bkggds.vpnhostpot;

import android.os.ParcelFileDescriptor;

interface IGateway {
    String start(in ParcelFileDescriptor binary);
    String stop();
    String status();
    String setProxy(in ParcelFileDescriptor binary, boolean enabled, int port, String bindIp);
}
