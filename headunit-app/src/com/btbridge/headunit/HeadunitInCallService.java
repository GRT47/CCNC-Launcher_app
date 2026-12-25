package com.btbridge.headunit;

import android.content.Intent;
import android.telecom.Call;
import android.telecom.CallAudioState;
import android.telecom.InCallService;
import android.util.Log;

import java.util.List;

/**
 * Telecom InCallService handling calls placed/received through Android's HfpClientConnectionService.
 */
public class HeadunitInCallService extends InCallService {
    private static final String TAG = "BtHeadunitInCallSvc";

    private final Call.Callback mCallCallback = new Call.Callback() {
        @Override
        public void onStateChanged(Call call, int state) {
            Log.i(TAG, "Call state changed: " + CallStateHub.stateLabel(state));
            Call primary = pickPrimaryCall();
            CallStateHub.setPrimaryCall(primary);
            int pState = primary != null ? primary.getDetails().getState() : Call.STATE_DISCONNECTED;
            ActiveCallOverlay.sync(HeadunitInCallService.this, primary, pState);
        }

        @Override
        public void onDetailsChanged(Call call, Call.Details details) {
            CallStateHub.onCallUpdated();
            Call primary = pickPrimaryCall();
            int pState = primary != null ? primary.getDetails().getState() : Call.STATE_DISCONNECTED;
            ActiveCallOverlay.sync(HeadunitInCallService.this, primary, pState);
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        CallStateHub.attachService(this);
        Log.i(TAG, "HeadunitInCallService created");
    }

    @Override
    public void onDestroy() {
        ActiveCallOverlay.forceHide();
        CallStateHub.detachService(this);
        super.onDestroy();
        Log.i(TAG, "HeadunitInCallService destroyed");
    }

    @Override
    public void onCallAdded(Call call) {
        super.onCallAdded(call);
        Log.i(TAG, "Call added: " + CallStateHub.callerLabel(call));
        call.registerCallback(mCallCallback);
        Call primary = pickPrimaryCall();
        CallStateHub.setPrimaryCall(primary);

        int st = primary != null ? primary.getDetails().getState() : Call.STATE_DISCONNECTED;
        if (st == Call.STATE_RINGING) {
            ActiveCallOverlay.sync(this, primary, st);
            Intent ui = new Intent(this, InCallActivity.class);
            ui.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_SINGLE_TOP
                    | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
            startActivity(ui);
        } else {
            // Non-ringing call (e.g. answered on steering wheel or outgoing): show floating overlay pill
            ActiveCallOverlay.sync(this, primary, st);
        }
    }

    @Override
    public void onCallRemoved(Call call) {
        call.unregisterCallback(mCallCallback);
        super.onCallRemoved(call);
        Log.i(TAG, "Call removed");
        Call primary = pickPrimaryCall();
        CallStateHub.setPrimaryCall(primary);
        int pState = primary != null ? primary.getDetails().getState() : Call.STATE_DISCONNECTED;
        ActiveCallOverlay.sync(this, primary, pState);
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onCallAudioStateChanged(CallAudioState audioState) {
        super.onCallAudioStateChanged(audioState);
        CallStateHub.setAudioState(audioState);
        ActiveCallOverlay.syncAudio(audioState);
    }

    private Call pickPrimaryCall() {
        List<Call> calls = getCalls();
        if (calls == null || calls.isEmpty()) return null;
        for (Call c : calls) {
            int st = c.getDetails().getState();
            if (st == Call.STATE_RINGING) return c;
        }
        for (Call c : calls) {
            int st = c.getDetails().getState();
            if (st == Call.STATE_ACTIVE || st == Call.STATE_DIALING || st == Call.STATE_CONNECTING) {
                return c;
            }
        }
        for (Call c : calls) {
            if (c.getDetails().getState() != Call.STATE_DISCONNECTED) return c;
        }
        return null;
    }
}
