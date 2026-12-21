package org.jenkinsci.plugins.p4.review;

import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.EnvVars;
import hudson.Extension;
import hudson.Util;
import hudson.model.Action;
import hudson.model.EnvironmentContributor;
import hudson.model.ParameterValue;
import hudson.model.ParametersAction;
import hudson.model.Queue;
import hudson.model.Run;
import hudson.model.TaskListener;
import hudson.model.queue.FoldableAction;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Restricted(NoExternalUse.class)
public class SafeParametersAction extends ParametersAction implements FoldableAction {

	private List<ParameterValue> internalParameters;

	public SafeParametersAction(@NonNull List<ParameterValue> params, @NonNull List<ParameterValue> internalParameters) {
		// Apply security to regular parameters
		super(params);
		this.internalParameters = internalParameters;
	}

	@Override
	public List<ParameterValue> getParameters() {
		List<ParameterValue> params = new ArrayList<>();
		List<ParameterValue> p = super.getParameters();
		params.addAll(p);
		params.addAll(internalParameters);
		return Collections.unmodifiableList(params);
	}

	@Override
	public ParameterValue getParameter(String name) {
		ParameterValue param = super.getParameter(name);
		if (param != null) {
			return param;
		}
		for (ParameterValue p : internalParameters) {
			if (p == null) continue;
			if (p.getName().equals(name))
				return p;
		}
		return null;
	}

	/**
	 * The Queue uses this to decide whether a new request duplicates an already queued item.
	 * <p>
	 * The default implementation in {@link ParametersAction} only compares the regular parameters, which are
	 * typically empty for Swarm triggered builds, so requests for different reviews were treated as duplicates
	 * and only the first review was built.
	 * <p>
	 * For a review build, a request is a duplicate only of a queued item for the same review; that item is then
	 * updated with the latest request, see {@link #foldIntoExisting}. Requests for a different review (or for no
	 * review) are scheduled as a new item. Without a review, all parameters (including internal ones) are compared.
	 */
	@Override
	public boolean shouldSchedule(List<Action> actions) {
		String review = getReview();
		if (review != null) {
			for (SafeParametersAction other : Util.filter(actions, SafeParametersAction.class)) {
				if (review.equals(other.getReview())) {
					return false;
				}
			}
			return true;
		}

		List<ParametersAction> others = Util.filter(actions, ParametersAction.class);
		if (others.isEmpty()) {
			return !getParameters().isEmpty();
		}
		Set<ParameterValue> params = new HashSet<>();
		for (ParametersAction other : others) {
			params.addAll(other.getParameters());
		}
		return !params.equals(new HashSet<>(getParameters()));
	}

	/**
	 * Called by the Queue for the queued item this request duplicates (same review). Replace the queued
	 * parameters with the latest ones, so the build reports to the Swarm callback URLs (update/pass/fail) of the
	 * latest version of the review. The queued item keeps its place in the queue.
	 */
	@Override
	public void foldIntoExisting(@NonNull Queue.Item item, @NonNull Queue.Task owner, @NonNull List<Action> otherActions) {
		item.addOrReplaceAction(this);
	}

	private String getReview() {
		ParameterValue review = getParameter(ReviewProp.SWARM_REVIEW.getProp());
		if (review == null || review.getValue() == null) {
			return null;
		}
		String value = String.valueOf(review.getValue()).trim();
		return value.isEmpty() ? null : value;
	}

	List<ParameterValue> getInternalParameters() {
		return Collections.unmodifiableList(internalParameters);
	}

	@Extension
	public static final class SafeParametersActionEnvironmentContributor extends EnvironmentContributor {

		@Override
		public void buildEnvironmentFor(@NonNull Run r, @NonNull EnvVars envs, @NonNull TaskListener listener) {
			SafeParametersAction action = r.getAction(SafeParametersAction.class);
			if (action != null) {
				for (ParameterValue pv : action.getInternalParameters()) {
					envs.put(pv.getName(), String.valueOf(pv.getValue()));
				}
			}
		}
	}

}
