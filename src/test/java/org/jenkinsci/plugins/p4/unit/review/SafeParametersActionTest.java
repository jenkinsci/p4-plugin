package org.jenkinsci.plugins.p4.unit.review;

import hudson.model.Action;
import hudson.model.ParameterValue;
import hudson.model.StringParameterValue;
import org.jenkinsci.plugins.p4.review.SafeParametersAction;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SafeParametersActionTest {

	private static SafeParametersAction swarm(String review, String update) {
		List<ParameterValue> internal = List.of(
				new StringParameterValue("review", review),
				new StringParameterValue("status", "shelved"),
				new StringParameterValue("update", update));
		return new SafeParametersAction(List.of(), internal);
	}

	@Test
	void testDifferentReviewsAreScheduledSeparately() {
		SafeParametersAction queued = swarm("100", "https://swarm/runs/1");
		SafeParametersAction incoming = swarm("200", "https://swarm/runs/2");

		assertTrue(queued.shouldSchedule(List.<Action>of(incoming)));
		assertTrue(incoming.shouldSchedule(List.<Action>of(queued)));
	}

	@Test
	void testNewVersionOfSameReviewIsDuplicate() {
		SafeParametersAction queued = swarm("100", "https://swarm/runs/1");
		SafeParametersAction incoming = swarm("100", "https://swarm/runs/2");

		assertFalse(queued.shouldSchedule(List.<Action>of(incoming)));
		assertFalse(incoming.shouldSchedule(List.<Action>of(queued)));
	}

	@Test
	void testReviewIsNotDuplicateOfNonReviewBuild() {
		SafeParametersAction review = swarm("100", "https://swarm/runs/1");
		SafeParametersAction plain = new SafeParametersAction(List.of(new StringParameterValue("change", "now")), List.of());

		assertTrue(review.shouldSchedule(List.of()));
		assertTrue(review.shouldSchedule(List.<Action>of(plain)));
	}

	@Test
	void testWithoutReviewAllParametersAreCompared() {
		SafeParametersAction a = new SafeParametersAction(List.of(), List.of(new StringParameterValue("change", "1")));
		SafeParametersAction b = new SafeParametersAction(List.of(), List.of(new StringParameterValue("change", "2")));
		SafeParametersAction c = new SafeParametersAction(List.of(), List.of(new StringParameterValue("change", "1")));

		assertTrue(a.shouldSchedule(List.<Action>of(b)));
		assertFalse(a.shouldSchedule(List.<Action>of(c)));
		assertFalse(new SafeParametersAction(List.of(), List.of()).shouldSchedule(List.of()));
	}
}
