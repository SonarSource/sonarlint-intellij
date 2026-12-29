# IntelliJ review focus

- Trace UI access to the EDT and expensive work to background execution before flagging a threading problem.
- Check PSI/project-model access against read actions and object lifetimes, using existing platform helpers.
- Follow cancellation across asynchronous work and callbacks after project, module, or UI disposal.
- Flag a missing test only for a new feature with a concrete risk of serious user impact. Verify that existing tests miss the scenario and state the trigger and expected outcome. Stay silent if coverage is uncertain or another finding already covers the risk.
