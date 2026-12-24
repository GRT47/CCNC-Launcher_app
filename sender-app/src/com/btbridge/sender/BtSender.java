package com.btbridge.sender;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * Sends a single UTF-8 JSON destination line to the BT Headunit RFCOMM server and waits for "OK".
 */
public final class BtSender {
    public static final UUID BRIDGE_UUID = UUID.fromString("b7b21d6e-4c1a-4f3b-9e8a-7f3a2c1d0001");

    public static final class SendResult {
        public final boolean ok;
        public final String message;
        public SendResult(boolean ok, String message) {
            this.ok = ok;
            this.message = message;
        }
    }

    private BtSender() {}

    public static SendResult send(BluetoothAdapter adapter, BluetoothDevice device, DestParser.Destination dest) {
        if (adapter == null || !adapter.isEnabled()) {
            return new SendResult(false, "블루투스가 꺼져 있습니다.");
        }
        if (device == null) {
            return new SendResult(false, "전송할 헤드유닛 기기를 선택해 주세요.");
        }
        if (dest == null || (!dest.hasCoords && dest.query.isEmpty() && dest.name.isEmpty())) {
            return new SendResult(false, "전송할 목적지 정보가 없습니다.");
        }

        try {
            JSONObject obj = new JSONObject();
            obj.put("v", 1);
            obj.put("name", dest.name);
            obj.put("query", dest.query);
            if (dest.hasCoords) {
                obj.put("lat", dest.lat);
                obj.put("lng", dest.lng);
            }
            String payload = obj.toString() + "\n";

            try { adapter.cancelDiscovery(); } catch (Throwable ignored) {}

            BluetoothSocket sock = null;
            Exception lastErr = null;
            for (int attempt = 0; attempt < 2; attempt++) {
                try {
                    sock = (attempt == 0)
                            ? device.createRfcommSocketToServiceRecord(BRIDGE_UUID)
                            : device.createInsecureRfcommSocketToServiceRecord(BRIDGE_UUID);
                    sock.connect();
                    lastErr = null;
                    break;
                } catch (Exception e) {
                    lastErr = e;
                    if (sock != null) {
                        try { sock.close(); } catch (Throwable ignored) {}
                        sock = null;
                    }
                    try { Thread.sleep(300L); } catch (InterruptedException ignored) {}
                }
            }
            if (sock == null) {
                return new SendResult(false, "헤드유닛 연결 실패: "
                        + (lastErr != null ? lastErr.getMessage() : "알 수 없음"));
            }

            try {
                OutputStream os = sock.getOutputStream();
                os.write(payload.getBytes(StandardCharsets.UTF_8));
                os.flush();

                BufferedReader br = new BufferedReader(
                        new InputStreamReader(sock.getInputStream(), StandardCharsets.UTF_8));
                String reply = br.readLine();
                if (reply != null && reply.trim().startsWith("OK")) {
                    return new SendResult(true, "전송 완료: " + dest.displayLabel());
                }
                return new SendResult(false, "헤드유닛 응답 오류: " + (reply != null ? reply : "응답 없음"));
            } finally {
                try { sock.close(); } catch (Throwable ignored) {}
            }
        } catch (Throwable t) {
            return new SendResult(false, "전송 오류: " + t.getMessage());
        }
    }
}
