# How to change something

1. **Start it.** `make demo` shows the whole system. For work on the code: [getting started](docs/getting-started.md).
2. **Change it on a branch**, with a test that fails without the change.
3. **Check it.** `make check` and `make test`. The pipeline does the same and more: [what is checked](docs/pipeline.md).
4. **Open a pull request.** Small ones are easier to read. Please say what changes and why.

**Good to know**

- **Matching:** a wrong match is worse than none. `make mutation` shows whether the tests notice a mistake there.
- **A contract between two services** changes with the code: the tests write it to `contracts/`, and the new file belongs to the commit.
- **Workflows of Temporal** can run for days. Read [how they are released](docs/adr/0013-pinned-workflow-versions.md) before you change one.
- **No real names, account numbers or passwords**, also not in test data. `make hooks` stops the passwords.
- **A security problem** is not an issue: [report it privately](SECURITY.md).

With a pull request you agree that your change is published under the [MIT license](LICENSE).
