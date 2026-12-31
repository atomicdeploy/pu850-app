package com.pandcaspian.indicator.utils;

import android.app.ProgressDialog;
import android.os.AsyncTask;
import android.view.ContextThemeWrapper;
import android.widget.Toast;

import com.pandcaspian.indicator.MainActivity;
import com.pandcaspian.indicator.R;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;

public class HttpRequest extends AsyncTask<String, Integer, String> {
	private final MainActivity context;
	private final DeviceSession session;
	private final long generation;
	private ProgressDialog progressDialog;
	private String path;
	private byte[] bulk;
	private int status;
	private String responseMessage;
	private Exception failure;
	private boolean started;
	public boolean inBackground = false, showProgress = false;
	public boolean collectAsBulk = false;

	public HttpRequest(MainActivity context) {
		this.context = context;
		session = context.deviceSession();
		generation = context.connectionGeneration();
	}

	public boolean current() {
		return context.connectionGeneration() == generation && context.deviceSession() == session
				&& !context.isFinishing() && !context.isDestroyed();
	}

	@Override
	protected void onPreExecute() {
		if (!current()) {
			cancel(true);
			return;
		}
		if (!inBackground && (context.isPerformingRequest || (context.lastReadStatus == 1 && session != null))) {
			if (context.lastReadStatus != 1) {
				context.makeToast(context, R.string.str_another_request_already_performing,
						R.drawable.ic_icon_wait, Toast.LENGTH_LONG).show();
			} else {
				context.displayResult(context.getString(R.string.str_operation_not_permitted));
			}
			cancel(true);
			return;
		}
		if (!inBackground) {
			started = true;
			context.isPerformingRequest = true;
			context.refreshConnectButton();
		}
		if (showProgress) {
			progressDialog = new ProgressDialog(new ContextThemeWrapper(context, R.style.ProgressDialogStyle));
			progressDialog.setMessage(context.getString(R.string.str_performing_request));
			progressDialog.setCancelable(true);
			progressDialog.setIndeterminate(true);
			progressDialog.setOnCancelListener(dialog -> cancel(true));
			progressDialog.getWindow().setBackgroundDrawable(context.getResources().getDrawable(R.drawable.rounded_dialog));
			progressDialog.show();
		}
	}

	@Override
	protected String doInBackground(String... params) {
		if (isCancelled() || !current()) return null;
		HttpURLConnection connection = null;
		try {
			URL url = new URL(params[0]);
			path = url.getPath();
			String method = params.length > 1 && !params[1].isEmpty() ? params[1] : "GET";

			// The separate Internet clock check must never receive the PU bearer.
			boolean clock = "HEAD".equals(method) && "https://www.gstatic.com/".equals(params[0]);
			connection = (HttpURLConnection) (clock ? url.openConnection() : url.openConnection(Proxy.NO_PROXY));
			connection.setConnectTimeout(10000);
			connection.setReadTimeout(10000);
			connection.setInstanceFollowRedirects(false);
			connection.setUseCaches(false);
			connection.setRequestMethod(method);
			if (!clock) {
				if (session != null) {
					session.authorize(connection);
				} else if (!method.equals("GET") || !("/pu".equals(path) || "/lang".equals(path))) {
					status = 401;
					return null;
				}
			}
			if (isCancelled() || !current()) return null;
			status = connection.getResponseCode();
			if (clock) {
				String dateHeader = connection.getHeaderField("Date");
				if (dateHeader != null && current() && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
					ZonedDateTime date = ZonedDateTime.parse(dateHeader, DateTimeFormatter.RFC_1123_DATE_TIME);
					LocalDateTime local = date.withZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime();
					context.onDateTimeReceived(local, connection.getHeaderField("Server"));
				}
				return null;
			}
			if (status != 200) {
				responseMessage = connection.getResponseMessage();
				return null;
			}
			try (InputStream input = new BufferedInputStream(connection.getInputStream())) {
				if (collectAsBulk) {
					ByteArrayOutputStream buffer = new ByteArrayOutputStream();
					byte[] data = new byte[2048];
					int count;
					while ((count = input.read(data)) != -1) {
						if (isCancelled() || !current()) return null;
						buffer.write(data, 0, count);
					}
					bulk = buffer.toByteArray();
					return buffer.toString("UTF-8");
				}
				BufferedReader reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8));
				StringBuilder content = new StringBuilder();
				String line;
				while ((line = reader.readLine()) != null) {
					if (isCancelled() || !current()) return null;
					content.append(line).append("\n");
				}
				return content.toString();
			}
		} catch (Exception e) {
			failure = e;
			return null;
		} finally {
			if (connection != null) connection.disconnect();
		}
	}

	private boolean finishRequest() {
		if (progressDialog != null && !context.isDestroyed()) progressDialog.dismiss();
		if (!current() || !started) return false;
		context.isPerformingRequest = false;
		context.refreshConnectButton();
		return true;
	}

	@Override
	protected void onPostExecute(String result) {
		if (!finishRequest() || isCancelled()) return;
		if (failure != null) {
			context.onHttpError(failure, this);
		} else if (status != 200) {
			context.onHttpError(status, responseMessage, path, this);
		} else {
			if (bulk != null) context.BulkData = bulk;
			context.updateResults(path, result);
		}
	}

	@Override
	protected void onCancelled() {
		finishRequest();
	}
}
