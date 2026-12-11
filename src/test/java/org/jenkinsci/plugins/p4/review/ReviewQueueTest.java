package org.jenkinsci.plugins.p4.review;

import hudson.model.Action;
import hudson.model.Cause;
import hudson.model.CauseAction;
import hudson.model.FreeStyleProject;
import hudson.model.ParameterValue;
import hudson.model.Queue;
import hudson.model.StringParameterValue;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.LogRecorder;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;
import org.kohsuke.stapler.StaplerRequest2;
import org.kohsuke.stapler.StaplerResponse2;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.jvnet.hudson.test.LogRecorder.recorded;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@WithJenkins
class ReviewQueueTest {

	private static final int QUIET = 3600;

	private static Queue.Item schedule(JenkinsRule j, FreeStyleProject p, String review, String update) {
		List<ParameterValue> internal = List.of(
				new StringParameterValue("review", review),
				new StringParameterValue("status", "shelved"),
				new StringParameterValue("update", update));
		List<Action> actions = List.of(
				new SafeParametersAction(List.of(), internal),
				new CauseAction(new Cause.UserIdCause()));
		Queue.Item item = j.jenkins.getQueue().schedule2(p, QUIET, actions).getItem();
		assertNotNull(item);
		return item;
	}

	private static void request(FreeStyleProject p, StaplerResponse2 rsp, String review, String update) throws Exception {
		Map<String, String> params = Map.of("review", review, "status", "shelved", "update", update);
		StaplerRequest2 req = mock(StaplerRequest2.class);
		when(req.getParameterNames()).thenReturn(Collections.enumeration(params.keySet()));
		for (Map.Entry<String, String> e : params.entrySet()) {
			when(req.getParameterValues(e.getKey())).thenReturn(new String[]{e.getValue()});
		}
		new ReviewAction<>(p).doBuild(req, rsp);
	}

	private static FreeStyleProject createQueuedProject(JenkinsRule j, String name, int reviews) throws Exception {
		FreeStyleProject p = j.createFreeStyleProject(name);
		p.setQuietPeriod(QUIET);
		StaplerResponse2 rsp = mock(StaplerResponse2.class);
		for (int i = 1; i <= reviews; i++) {
			request(p, rsp, String.valueOf(i), "https://swarm/runs/" + i + "-1");
		}
		verify(rsp, never()).sendError(anyInt(), anyString());
		assertEquals(reviews, j.jenkins.getQueue().getItems(p).size());
		return p;
	}

	private static String param(Queue.Item item, String name) {
		return String.valueOf(item.getAction(SafeParametersAction.class).getParameter(name).getValue());
	}

	@Test
	void testQueuedReviewIsUpdatedWithLatestRequest(JenkinsRule j) throws Exception {
		FreeStyleProject p = j.createFreeStyleProject("review-queue");
		Queue queue = j.jenkins.getQueue();

		Queue.Item first = schedule(j, p, "100", "https://swarm/runs/100-1");
		Queue.Item other = schedule(j, p, "200", "https://swarm/runs/200-1");

		// No queued build for review 200: a new item is added
		assertEquals(2, queue.getItems(p).size());

		// New version of review 100: the queued item for review 100 is updated in place
		Queue.Item folded = schedule(j, p, "100", "https://swarm/runs/100-2");
		assertSame(first, folded);
		assertEquals(2, queue.getItems(p).size());
		assertEquals("https://swarm/runs/100-2", param(first, "update"));
		assertEquals(1, first.getActions(SafeParametersAction.class).size());

		// The queued item for the other review is left untouched
		assertEquals("200", param(other, "review"));
		assertEquals("https://swarm/runs/200-1", param(other, "update"));
	}

	@Test
	void testReviewRequestIsRefusedWhenQueueIsFull(JenkinsRule j) throws Exception {
		FreeStyleProject p = createQueuedProject(j, "review-queue-full", 10);
		StaplerResponse2 rsp = mock(StaplerResponse2.class);

		try (LogRecorder logs = new LogRecorder().record(ReviewAction.class, Level.SEVERE).capture(10)) {
			request(p, rsp, "11", "https://swarm/runs/11-1");

			assertEquals(10, j.jenkins.getQueue().getItems(p).size());
			verify(rsp).sendError(anyInt(), anyString());
			verify(rsp, never()).sendRedirect("../");
			assertThat(logs, recorded(Level.SEVERE, allOf(
					containsString("review-queue-full"), containsString("11"), containsString("10"))));
		}
	}

	@Test
	void testQueuedReviewIsUpdatedWhenQueueIsFull(JenkinsRule j) throws Exception {
		FreeStyleProject p = createQueuedProject(j, "review-queue-full-update", 10);
		StaplerResponse2 rsp = mock(StaplerResponse2.class);

		request(p, rsp, "1", "https://swarm/runs/1-2");

		List<Queue.Item> items = j.jenkins.getQueue().getItems(p);
		assertEquals(10, items.size());
		verify(rsp, never()).sendError(anyInt(), anyString());
		verify(rsp).sendRedirect("../");
		Queue.Item first = items.stream().filter(i -> "1".equals(param(i, "review"))).findFirst().orElseThrow();
		assertEquals("https://swarm/runs/1-2", param(first, "update"));
	}

	@Test
	void testQueueLimitIsConfigurable(JenkinsRule j) throws Exception {
		String key = ReviewAction.class.getName() + ".maxQueuedItems";
		System.setProperty(key, "2");
		try {
			FreeStyleProject p = createQueuedProject(j, "review-queue-limit", 2);
			StaplerResponse2 rsp = mock(StaplerResponse2.class);

			request(p, rsp, "3", "https://swarm/runs/3-1");

			assertEquals(2, j.jenkins.getQueue().getItems(p).size());
			verify(rsp).sendError(anyInt(), anyString());
		} finally {
			System.clearProperty(key);
		}
	}
}
