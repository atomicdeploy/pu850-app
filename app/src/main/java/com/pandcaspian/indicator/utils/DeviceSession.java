package com.pandcaspian.indicator.utils;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** A PU session is valid only for the exact controller that issued it. */
public final class DeviceSession {
	@FunctionalInterface
	public interface Transport {
		HttpURLConnection open(URL url) throws IOException;
	}

	private final Transport network;
	private final String authority;
	private final String bearer;
	public final int level;
	public final boolean executable;

	public DeviceSession(Transport network, String authority, String token, int level, boolean executable) {
		if (network == null || !validAddress(authority) || token == null || !token.matches("[0-9a-fA-F]{32}")
				|| !validLevel(level)) {
			throw new IllegalArgumentException("Invalid PU session");
		}
		this.network = network;
		this.authority = authority;
		this.bearer = "Bearer " + token;
		this.level = level;
		this.executable = executable;
	}

	public static boolean validLevel(int level) {
		return level >= 1 && level <= 27;
	}

	public static boolean canManage(int level, boolean executable) {
		return executable && (level == 21 || level == 26 || level == 27);
	}

	public static boolean validAddress(String address) {
		if (address == null || address.endsWith(":")) return false;
		try {
			URI uri = URI.create("http://" + address);
			return uri.getHost() != null && uri.getRawUserInfo() == null
					&& address.equals(uri.getRawAuthority())
					&& uri.getPort() != 0 && uri.getPort() <= 65535;
		} catch (IllegalArgumentException invalid) {
			return false;
		}
	}

	public static boolean validPassword(String value) {
		return value != null && value.matches("[ -~]{1,15}");
	}

	public static final class Rejected extends IOException {
		public final int status;
		private Rejected(int status) {
			super("PU login failed");
			this.status = status;
		}
	}

	private static HttpURLConnection post(Transport network, String address, String path) throws IOException {
		if (!validAddress(address)) throw new IOException("Invalid PU address");
		URL url = new URL("http://" + address + path);
		HttpURLConnection connection = network.open(url);
		connection.setRequestMethod("POST");
		connection.setConnectTimeout(4000);
		connection.setReadTimeout(10000);
		connection.setInstanceFollowRedirects(false);
		connection.setUseCaches(false);
		connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
		connection.setDoOutput(true);
		return connection;
	}

	/** Read a bounded login response. Never put the password in the URI or diagnostics. */
	public static String login(Transport network, String address, String password) throws IOException {
		if (!validPassword(password)) throw new Rejected(400);
		HttpURLConnection connection = post(network, address, "/login");
		byte[] form = ("password=" + URLEncoder.encode(password, "UTF-8")).getBytes(StandardCharsets.US_ASCII);
		try {
			connection.setFixedLengthStreamingMode(form.length);
			try (OutputStream out = connection.getOutputStream()) {
				out.write(form);
			}
			int status = connection.getResponseCode();
			if (status != HttpURLConnection.HTTP_OK) throw new Rejected(status);
			try (InputStream input = connection.getInputStream()) {
				ByteArrayOutputStream result = new ByteArrayOutputStream();
				byte[] block = new byte[256];
				int count;
				while ((count = input.read(block)) != -1) {
					if (result.size() + count > 1024) throw new IOException("Invalid PU response");
					result.write(block, 0, count);
				}
				return result.toString("UTF-8");
			}
		} finally {
			Arrays.fill(form, (byte) 0);
			connection.disconnect();
		}
	}

	HttpURLConnection openAuthorized(URL url) throws IOException {
		HttpURLConnection connection = network.open(url);
		try {
			authorize(connection);
			return connection;
		} catch (RuntimeException wrongEndpoint) {
			connection.disconnect();
			throw wrongEndpoint;
		}
	}

	void authorize(HttpURLConnection connection) {
		URL url = connection.getURL();
		if (!"http".equals(url.getProtocol()) || !authority.equalsIgnoreCase(url.getAuthority())
				|| url.getUserInfo() != null || url.getRef() != null) {
			throw new IllegalArgumentException("Wrong PU endpoint");
		}
		connection.setInstanceFollowRedirects(false);
		connection.setUseCaches(false);
		connection.setRequestProperty("Authorization", bearer);
	}

	String socketAuthorization(URI uri) {
		if (!"ws".equals(uri.getScheme()) || !authority.equalsIgnoreCase(uri.getRawAuthority())
				|| !"/ws".equals(uri.getRawPath()) || uri.getRawQuery() != null || uri.getRawFragment() != null) {
			throw new IllegalArgumentException("Wrong PU socket");
		}
		return bearer;
	}

	/** Local credentials are already forgotten when this best-effort revocation runs. */
	public void logout() {
		try {
			HttpURLConnection connection = post(network, authority, "/logout");
			try {
				authorize(connection);
				connection.setReadTimeout(4000);
				connection.setFixedLengthStreamingMode(0);
				connection.getOutputStream().close();
				connection.getResponseCode();
			} finally {
				connection.disconnect();
			}
		} catch (IOException unreachable) {
			// A disconnected controller will expire its session independently.
		}
	}
}
