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
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;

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
}
