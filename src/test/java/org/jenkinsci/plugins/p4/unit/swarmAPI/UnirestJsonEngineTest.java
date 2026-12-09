package org.jenkinsci.plugins.p4.unit.swarmAPI;

import kong.unirest.core.json.CoreFactory;
import kong.unirest.core.json.JsonEngine;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * Regression test for https://github.com/jenkinsci/p4-plugin/issues/1608
 * <p>
 * Unirest finds its JSON engine either with ServiceLoader, which uses the thread context class loader, or by class
 * name with its own class loader. In Jenkins the context class loader of an executor thread does not see the jars
 * bundled in the plugin, so only the lookup by class name works there. Without an engine,
 * kong.unirest.core.json.JSONObject fails to initialize and every Swarm API call fails.
 */
class UnirestJsonEngineTest {

	@Test
	void testJsonEngineIsFoundWithoutContextClassLoader() {
		Thread thread = Thread.currentThread();
		ClassLoader original = thread.getContextClassLoader();
		// A context class loader that cannot see the plugin's bundled jars, as in a Jenkins executor thread
		thread.setContextClassLoader(ClassLoader.getPlatformClassLoader());
		try {
			JsonEngine engine = CoreFactory.findEngine();
			assertNotNull(engine, "No Unirest JSON engine found by class name; is unirest-modules-gson bundled?");
		} finally {
			thread.setContextClassLoader(original);
		}
	}

	@Test
	void testJsonEngineIsFoundByClassName() {
		assertNotNull(CoreFactory.findEngineWithClassLoader());
	}
}
