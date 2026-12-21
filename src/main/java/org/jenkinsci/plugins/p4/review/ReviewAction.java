package org.jenkinsci.plugins.p4.review;

import hudson.model.Action;
import hudson.model.Cause;
import hudson.model.CauseAction;
import hudson.model.ChoiceParameterDefinition;
import hudson.model.Item;
import hudson.model.Job;
import hudson.model.ParameterDefinition;
import hudson.model.ParameterValue;
import hudson.model.Queue;
import hudson.model.StringParameterDefinition;
import hudson.model.StringParameterValue;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletResponse;
import jenkins.model.Jenkins;
import jenkins.model.ParameterizedJobMixIn.ParameterizedJob;
import jenkins.util.SystemProperties;
import jenkins.util.TimeDuration;
import net.sf.json.JSONObject;
import org.kohsuke.stapler.StaplerRequest2;
import org.kohsuke.stapler.StaplerResponse2;
import org.kohsuke.stapler.verb.POST;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Logger;

public class ReviewAction<T extends Job<?, ?> & ParameterizedJob<?, ?>> implements Action {

	private static final Logger logger = Logger.getLogger(ReviewAction.class.getName());

	/**
	 * System property for the maximum number of queued items per job, e.g.
	 * {@code -Dorg.jenkinsci.plugins.p4.review.ReviewAction.maxQueuedItems=20}.
	 */
	private static final String MAX_QUEUED_ITEMS = ReviewAction.class.getName() + ".maxQueuedItems";
	private static final int DEFAULT_MAX_QUEUED_ITEMS = 10;

	private final T project;

	public ReviewAction(T project) {
		this.project = project;
	}

	public T getProject() {
		return project;
	}

	public String getIconFileName() {
		return "symbol-swarm-review plugin-p4";
	}

	public String getDisplayName() {
		return "Build Review";
	}

	public String getUrlName() {
		return "review";
	}

	/**
	 * Jelly Method
	 *
	 * @return List of Parameters
	 */
	public List<StringParameterValue> getAvailableParameters() {
		List<StringParameterValue> stringParameters = new ArrayList<>();

		for (ParameterDefinition parameterDefinition : getParameterDefinitions()) {
			StringParameterValue stringParameter = new StringParameterValue(parameterDefinition.getName(),
					parameterDefinition.getDescription());
			stringParameters.add(stringParameter);
		}

		return stringParameters;
	}

	@POST
	public void doBuildSubmit(StaplerRequest2 req, StaplerResponse2 rsp) throws IOException, ServletException {

		project.checkPermission(Item.BUILD);

		JSONObject formData = req.getSubmittedForm();
		if (!formData.isEmpty()) {
			doBuild(req, rsp);
		}
	}

	@POST
	public void doBuild(StaplerRequest2 req, StaplerResponse2 rsp) throws IOException {

		project.checkPermission(Item.BUILD);

		List<ParameterValue> values = new ArrayList<>();
		List<ParameterDefinition> defs = new ArrayList<>();

		Enumeration<?> names = req.getParameterNames();
		while (names.hasMoreElements()) {
			String name = (String) names.nextElement();
			defs.add(new StringParameterDefinition(name, null));
		}

		for (ParameterDefinition d : defs) {
			StringParameterValue value = (StringParameterValue) d.createValue(req);
			if (value == null || value.getValue() == null) {
				continue;
			}
			String s = value.getValue();
			if (s != null && !s.isEmpty()) {
				values.add(value);
			}
		}

		// Schedule build
		TimeDuration delay = new TimeDuration(project.getQuietPeriod());
		CauseAction cause = new CauseAction(new Cause.UserIdCause());

		List<ParameterValue> internalParams = extractAndRemoveInternalParameters(values);
		SafeParametersAction params = new SafeParametersAction(values, internalParams);

		Jenkins j = Jenkins.get();
		Queue queue = j.getQueue();
		AtomicBoolean refused = new AtomicBoolean();
		Queue.withLock(() -> {
			if (isQueueFull(queue, params)) {
				refused.set(true);
				return;
			}
			queue.schedule(project, delay.getTimeInSeconds(), params, cause);
		});

		if (refused.get()) {
			ParameterValue review = params.getParameter(ReviewProp.SWARM_REVIEW.getProp());
			logger.severe("Build request for review " + (review == null ? null : review.getValue()) + " refused: job '"
					+ project.getFullName() + "' already has " + getMaxQueuedItems() + " queued items (limit set by -D"
					+ MAX_QUEUED_ITEMS + ")");
			rsp.sendError(HttpServletResponse.SC_SERVICE_UNAVAILABLE, "Too many queued builds for " + project.getFullName());
			return;
		}

		// send the user back to the job top page.
		rsp.sendRedirect("../");
	}

	/**
	 * It extracts and removes internal parameters from the full list of parameters as they need to be managed
	 * in a special way for security reasons (related to SECURITY-170).
	 *
	 * @param values internal parameters values (internal parameters are defined in {@link #getParameterDefinitions()}
	 * @return internal parameters values
	 */
	private List<ParameterValue> extractAndRemoveInternalParameters(List<ParameterValue> values) {
		List<ParameterValue> internal = new ArrayList<>();
		List<ParameterDefinition> parameterDefinitions = getParameterDefinitions();
		Iterator<ParameterValue> it = values.iterator();
		while (it.hasNext()) {
			ParameterValue next = it.next();
			for (ParameterDefinition pd : parameterDefinitions) {
				if (next.getName().equals(pd.getName())) {
					internal.add(next);
					it.remove();
					break;
				}
			}
		}
		return internal;
	}

	/**
	 * The job's queue is full when it holds the maximum number of items and the request would add a new item,
	 * rather than update a queued item (see {@link SafeParametersAction#shouldSchedule}).
	 */
	private boolean isQueueFull(Queue queue, SafeParametersAction params) {
		List<Queue.Item> items = queue.getItems(project);
		if (items.size() < getMaxQueuedItems()) {
			return false;
		}
		for (Queue.Item item : items) {
			if (!params.shouldSchedule(new ArrayList<>(item.getAllActions()))) {
				return false;
			}
		}
		return true;
	}

	private static int getMaxQueuedItems() {
		return SystemProperties.getInteger(MAX_QUEUED_ITEMS, DEFAULT_MAX_QUEUED_ITEMS);
	}

	private List<ParameterDefinition> getParameterDefinitions() {
		List<ParameterDefinition> swarm = new ArrayList<>();

		// Swarm parameters
		swarm.add(new StringParameterDefinition(ReviewProp.SWARM_REVIEW.getProp(), null));
		swarm.add(new StringParameterDefinition(ReviewProp.P4_CHANGE.getProp(), null));
		swarm.add(new ChoiceParameterDefinition(ReviewProp.SWARM_STATUS.getProp(),
							new String[]{"shelved", "committed", "submitted"}, "The review status"));
		swarm.add(new StringParameterDefinition(ReviewProp.SWARM_PASS.getProp(), null));
		swarm.add(new StringParameterDefinition(ReviewProp.SWARM_FAIL.getProp(), null));
		swarm.add(new StringParameterDefinition(ReviewProp.SWARM_UPDATE.getProp(), null));

		// Custom parameters
		swarm.add(new StringParameterDefinition(ReviewProp.P4_LABEL.toString(), null));

		return swarm;
	}
}
