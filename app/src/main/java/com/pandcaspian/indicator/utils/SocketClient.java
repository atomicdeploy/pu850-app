package com.pandcaspian.indicator.utils;

import android.app.ProgressDialog;
import android.net.Network;
import android.content.DialogInterface;
import android.view.ContextThemeWrapper;

import com.pandcaspian.indicator.MainActivity;
import com.pandcaspian.indicator.R;

import java.net.URI;

import org.java_websocket.client.WebSocketClient;
import org.java_websocket.handshake.ServerHandshake;

public class SocketClient extends WebSocketClient {
	private final MainActivity ctx;
	private final DeviceSession session;
	private final ProgressDialog progressDialog;

	public SocketClient(URI serverURI, MainActivity context, DeviceSession session, Network network) {
		super(serverURI);
		this.ctx = context;
		this.session = session;
		setSocketFactory(network.getSocketFactory());
		setDnsResolver(uri -> network.getByName(uri.getHost()));
		addHeader("Authorization", session.socketAuthorization(serverURI));
		setConnectionLostTimeout(10);

		progressDialog = new ProgressDialog(new ContextThemeWrapper(ctx, R.style.ProgressDialogStyle));
		progressDialog.setTitle(ctx.getString(R.string.str_connecting_to_device));
		progressDialog.setMessage(ctx.getString(R.string.str_wait_until_operation_finished));
		progressDialog.setCancelable(true);
		progressDialog.setIndeterminate(true);
		progressDialog.setProgressStyle(ProgressDialog.STYLE_SPINNER);
		progressDialog.setIcon(R.drawable.ic_icon_wifi);
		progressDialog.setOnCancelListener(dialog -> {
			if (current()) ctx.disconnectDevice();
		});
		progressDialog.setButton(DialogInterface.BUTTON_NEGATIVE, ctx.getString(R.string.Cancel),
				(dialog, which) -> progressDialog.cancel());
		progressDialog.getWindow().setBackgroundDrawable(ctx.getResources().getDrawable(R.drawable.rounded_dialog));
		progressDialog.show();
	}

	// Run only on the UI thread, immediately before dispatch. A late close or
	// message from the previous user must never update a replacement session.
	private boolean current() {
		return !ctx.isFinishing() && !ctx.isDestroyed() && ctx.mSocket == this && ctx.deviceSession() == session;
	}

	public void stop() {
		if (!ctx.isDestroyed()) progressDialog.dismiss();
		close();
	}

	@Override
	public void onOpen(ServerHandshake handshakeData) {
		ctx.runOnUiThread(() -> {
			if (!current() || !isOpen()) {
				stop();
				return;
			}
			progressDialog.dismiss();
			ctx.onWsConnected();
			if (current() && isOpen()) send("weight");
		});
	}

	@Override
	public void onClose(int code, String reason, boolean remote) {
		ctx.runOnUiThread(() -> {
			if (!ctx.isDestroyed()) progressDialog.dismiss();
			if (current()) ctx.onWsDisconnected(code, reason, remote);
		});
	}

	@Override
	public void onMessage(String message) {
		ctx.runOnUiThread(() -> {
			if (current() && isOpen()) ctx.onWsUpdate(message);
		});
	}

	@Override
	public void onError(Exception error) {
		// The close callback owns session cleanup and handshake rejection.
		ctx.runOnUiThread(() -> {
			if (current()) progressDialog.dismiss();
		});
	}
}
