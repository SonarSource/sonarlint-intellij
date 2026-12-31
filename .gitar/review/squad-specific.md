# IntelliJ review focus

- Trace UI access to the EDT and expensive work to background execution before flagging a threading problem.
- Check PSI/project-model access against read actions and object lifetimes, using existing platform helpers.
- Follow cancellation across asynchronous work and callbacks after project, module, or UI disposal.
- When reviewing new features, consider whether automated tests cover the main user journeys, relevant failure and recovery paths, and supported configurations affected by the change. Focus on scenarios that could regress unnoticed even if all existing tests pass. Check existing coverage first. Describe the missing scenario and expected behaviour, and avoid generic requests for additional tests.
