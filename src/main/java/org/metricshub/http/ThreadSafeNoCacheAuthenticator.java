package org.metricshub.http;

/*-
 * ╱╲╱╲╱╲╱╲╱╲╱╲╱╲╱╲╱╲╱╲╱╲╱╲╱╲╱╲╱╲╱╲╱╲╱╲╱╲╱╲
 * HTTP Java Client
 * ჻჻჻჻჻჻
 * Copyright (C) 2023 MetricsHub
 * ჻჻჻჻჻჻
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 * ╲╱╲╱╲╱╲╱╲╱╲╱╲╱╲╱╲╱╲╱╲╱╲╱╲╱╲╱╲╱╲╱╲╱╲╱╲╱╲╱
 */

import java.net.Authenticator;
import java.net.HttpURLConnection;
import java.net.PasswordAuthentication;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedList;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The ThreadSafeNoCacheAuthenticator class is used to provide the specified username/password for the
 * Web site itself, or for the proxy.
 * <p>
 * Additionally, it works around the incredibly annoying limitation of Java's UrlConnection
 * class and its underlying authentication mechanism, which is... gasp... not Thread-safe!
 * </p>
 * <p>
 * Also, this class works around the fact that Java's HTTP authentication mechanism uses a
 * cache for all credentials that worked once! Very annoying... again!
 * </p>
 * <p>
 * It must be known that authentication in Java's HTTP client (the HttpUrlConnection class)
 * is based on the Authenticator class, whose only method to specify credentials stores
 * the credentials in a static property.
 * </p>
 * <p>
 * <code>Authenticator.setDefault(Authenticator a)</code> is a joke... an annoying joke!
 * </p>
 * <p>
 * Anyway, we will store the credentials in a ConcurrentHashMap where the key is the current Thread.
 * It's the developer's responsibility to remove the credentials that he doesn't want to keep
 * in memory.
 * </p>
 * <p>
 * And we override the non-API AuthCache class to limit the caching mechanism to the request of the current
 * Thread, as a JVM-wide cache was causing unwanted behavior (like getting a successful HTTP response when
 * specifying a wrong password, simply because you provided the proper password once before...)
 * </p>
 * <p>
 * Finally, HttpUrlConnection asks again for credentials each time the server refuses them, and resends the
 * request until its retry limit (the http.maxRedirects system property, 20 by default): a refused password would
 * be sent 20 times. The credentials are therefore handed out once per request for a given requestor type,
 * requesting URL, scheme and realm: a second ask means that the server refused them.
 * </p>
 *
 * To use this class, you will need to do the following:
 * <br>
 * <code>
 * Authenticator.setDefault(ThreadSafeAuthenticator.getInstance()); <br>
 * <br>
 * ThreadSafeAuthenticator.setCredentials(username, password, proxyUsername, proxyPassword); <br>
 * <br>
 * // Then go ahead with your HttpUrlConnection request <br>
 * </code>
 *
 * @author bertrand
 */
@SuppressWarnings("restriction")
class ThreadSafeNoCacheAuthenticator extends Authenticator {

	/**
	 * One set of credentials that will be stored in the ConcurrentHashMap,
	 * associated to the Thread making the request
	 *
	 * @author bertrand
	 */
	private static class CredEntry {

		public String username;
		public char[] password;
		public String proxyUsername;
		public char[] proxyPassword;

		/**
		 * The credential asks already answered for the request, as requestor type, URL, scheme and realm
		 */
		final Set<String> served = new HashSet<String>();

		CredEntry(String pUsername, char[] pPassword, String pProxyUsername, char[] pProxyPassword) {
			username = pUsername;
			password = pPassword;
			proxyUsername = pProxyUsername;
			proxyPassword = pProxyPassword;
		}
	}

	/**
	 * Only this class can instantiate itself, as only one instance will ever be required
	 */
	private ThreadSafeNoCacheAuthenticator() {
		/* Nothing do to, it's just ro declare the Constructor as private */
	}

	/**
	 * There will be only one instance of this class, because there is no need
	 * for other instances, as everything is managed in static properties
	 */
	private static ThreadSafeNoCacheAuthenticator oneSingleAuthenticator;

	static {
		// Create the one instance required, as store it statically
		oneSingleAuthenticator = new ThreadSafeNoCacheAuthenticator();
	}

	/**
	 * @return the one single instance of ThreadSafeAuthenticator, to be used in
	 * <code>Authenticator.setDefault(ThreadSafeAuthenticator.getInstance()</code>
	 */
	public static ThreadSafeNoCacheAuthenticator getInstance() {
		return oneSingleAuthenticator;
	}

	/**
	 * The ConcurrentHashMap that stores the credentials to be used for each Thread.
	 * Each Thread needs to call <code>setCredentials(...)</code> with the credentials that will be
	 * used for upcoming HttpUrlConnection requests.
	 */
	private static ConcurrentHashMap<Thread, CredEntry> credList = new ConcurrentHashMap<Thread, CredEntry>();

	/**
	 * Sets the credentials that will be used in HttpUrlConnection requests made by this Thread.
	 * <p>
	 * <b>Warning!</b> Each Thread needs to set the credentials it needs to use with HttpUrlConnection.
	 * </p>
	 *
	 * @param pUsername The username to be used to authenticate with the HTTP server
	 * @param pPassword The associated password
	 * @param pProxyUsername The user name to be used to authenticate with the proxy server
	 * @param pProxyPassword The associated password
	 */
	public static void setCredentials(String pUsername, char[] pPassword, String pProxyUsername, char[] pProxyPassword) {
		credList.put(Thread.currentThread(), new CredEntry(pUsername, pPassword, pProxyUsername, pProxyPassword));
	}

	/**
	 * Sets the credentials that will be used in HttpUrlConnection requests made by this Thread.
	 * <p>
	 * <b>Warning!</b> Each Thread needs to set the credentials it needs to use with HttpUrlConnection.
	 * </p>
	 *
	 * @param pUsername The username to be used to authenticate with the HTTP server
	 * @param pPassword The associated password
	 */
	public static void setCredentials(String pUsername, char[] pPassword) {
		credList.put(Thread.currentThread(), new CredEntry(pUsername, pPassword, null, null));
	}

	/**
	 * Provides the credentials of one request to its connection: sets them for this Thread and installs the
	 * authenticator as the default one, as the Java 21+ variant of this class sets its own on the connection.
	 *
	 * @param connection The connection of the request, not connected yet
	 * @param pUsername The username to be used to authenticate with the HTTP server
	 * @param pPassword The associated password
	 * @param pProxyUsername The user name to be used to authenticate with the proxy server
	 * @param pProxyPassword The associated password
	 */
	static void install(
		HttpURLConnection connection,
		String pUsername,
		char[] pPassword,
		String pProxyUsername,
		char[] pProxyPassword
	) {
		RequestCache.clear();
		setCredentials(pUsername, pPassword, pProxyUsername, pProxyPassword);
		Authenticator.setDefault(oneSingleAuthenticator);
	}

	/**
	 * Removes the credentials associated to this Thread.
	 * <p>
	 * <b>IMPORTANT!</b> Make sure to clear the credentials once finished with the HttpUrlConnection,
	 * both for security reasons and to avoid memory leaks!
	 * </p>
	 */
	public static void clearCredentials() {
		credList.remove(Thread.currentThread());
		RequestCache.clear();
	}

	public PasswordAuthentication getPasswordAuthentication() {
		// Get the credentials of the current Thread
		CredEntry credEntry = credList.get(Thread.currentThread());
		if (credEntry == null) {
			// No credentials? Return null
			return null;
		}

		// The username and password for the server, if it's the server requesting it,
		// or for the proxy if it's the proxy requesting it
		final boolean proxy = getRequestorType() == RequestorType.PROXY;
		final String username = proxy ? credEntry.proxyUsername : credEntry.username;
		final char[] password = proxy ? credEntry.proxyPassword : credEntry.password;

		// Return null if we don't have the necessary credentials (which is the default implementation),
		// or if they were already handed out for this ask during the request: the server refused them
		if (username == null || password == null || !credEntry.served.add(askKey())) {
			return null;
		}
		return new PasswordAuthentication(username, password);
	}

	/**
	 * @return what the current ask is for: the requestor type, the requesting URL, the scheme and the realm
	 */
	private String askKey() {
		return getRequestorType() + " " + getRequestingURL() + " " + getRequestingScheme() + " " + getRequestingPrompt();
	}

	/**
	 * This class ensures that the credentials cached to authenticate with an HTTP server or a proxy only live for
	 * the request of the current Thread: HttpUrlConnection keeps the credentials of the proxy while it authenticates
	 * with the server, but a request never uses the credentials that worked for another request.
	 * <br>
	 * Courtesy of: https://stackoverflow.com/a/6049879/8494773 (which disables the cache entirely)
	 * @author so_mv
	 *
	 */
	static class RequestCache implements sun.net.www.protocol.http.AuthCache {

		/**
		 * The cache of the request of each Thread
		 */
		private static final ThreadLocal<sun.net.www.protocol.http.AuthCacheImpl> CACHE = new ThreadLocal<
			sun.net.www.protocol.http.AuthCacheImpl
		>() {
			@Override
			protected sun.net.www.protocol.http.AuthCacheImpl initialValue() {
				final sun.net.www.protocol.http.AuthCacheImpl cache = new sun.net.www.protocol.http.AuthCacheImpl();
				cache.setMap(new HashMap<String, LinkedList<sun.net.www.protocol.http.AuthCacheValue>>());
				return cache;
			}
		};

		/**
		 * Forgets what the request of this Thread cached
		 */
		static void clear() {
			CACHE.remove();
		}

		public void put(String pkey, sun.net.www.protocol.http.AuthCacheValue value) {
			CACHE.get().put(pkey, value);
		}

		public sun.net.www.protocol.http.AuthCacheValue get(String pkey, String skey) {
			return CACHE.get().get(pkey, skey);
		}

		public void remove(String pkey, sun.net.www.protocol.http.AuthCacheValue entry) {
			CACHE.get().remove(pkey, entry);
		}
	}

	static {
		sun.net.www.protocol.http.AuthCacheValue.setAuthCache(new RequestCache());
	}
}
