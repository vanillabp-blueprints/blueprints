![Header](./readme/vanillabp-headline.png)

# A runtime assembled from published workflow modules

[![Apache License V.2](https://img.shields.io/badge/License-Apache%202.0-blue.svg)](./LICENSE)

This is the setup larger organisations really run. Teams publish their workflow modules as
JARs. Somebody else assembles a runtime from them without having their sources. This blueprint
is the project of that somebody. Its application is a POM, a configuration file and two tests.
There is no Java code which wires anything, because it has nothing to wire with.

1. [What this blueprint shows](#what-this-blueprint-shows)<br>
   The aspect this blueprint explains, and why it is done this way.
2. [Delta to the base blueprint](#delta-to-the-base-blueprint)<br>
   What differs from the base blueprint, file by file.
3. [Running it](#running-it)<br>
   How to build it, start it and walk through it.
4. [How it works](#how-it-works)<br>
   The files which matter, in the order they are used.
5. [Documentation](#documentation)<br>
   Where the reference documentation answers the rest.
6. [Noteworthy & Contributors](#noteworthy--contributors)<br>
   Who develops VanillaBP.
7. [License](#license)<br>
   The terms under which you may use this code.

A delta on top of
[`module-multi`](https://github.com/vanillabp-blueprints/module-multi-springboot), whose
modules these are. What changes is where they come from. They have their own group, their own
version, their own package, and no relation to this project except a dependency.

## What this blueprint shows

![The loan approval process](docs/loan_approval.png)

![The loan repayment process](docs/loan_repayment.png)

Two use cases, two JARs, published by their teams as `com.acme.lending:loan-approval:1.4.0` and
`com.acme.lending:loan-repayment:2.1.0`. This project has neither their sources nor a say in
their versions. It collects them, configures the environment they run in, and ships the result.

### Discovery: what it takes to pick up a foreign module

Nothing, and that is the point. The application's package is `blueprint.application`, and the
modules live in `com.acme.*`. No scan of this application would ever reach them. Still, the
dependency is all it takes, because each module brings the wiring only it can know. The smoke
test proves it. It compares every workflow module which declares itself on the classpath with
the ones VanillaBP really wired.

**This comes from** `module-multi`. A module registers an auto-configuration in
`META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`. The recipe
is in
[the wiki](https://github.com/vanillabp/adapter-platform-integration/wiki/Workflow-modules-in-Spring-Boot#publishing-a-workflow-module-it-brings-its-own-wiring).

**And what to do with a module which does not.** You will meet one in practice. The application
declares `@ComponentScan`, `@EntityScan` and `@EnableJpaRepositories` with the module's package
names. It works. But then this project knows things about a foreign module which it should not:
the packages of its beans, its entities and its repositories. All of them may change in the
next version. Ask the team for an auto-configuration instead. This is the fallback, not the
way.

### Versioning: a module update is a dependency update

Every module carries its own version, and the application pins them in one place:

```xml
<dependencyManagement>
  <dependency>
    <groupId>com.acme.lending</groupId>
    <artifactId>loan-approval</artifactId>
    <version>1.4.0</version>
  </dependency>
  ...
```

To take a new version of a module, change one line there and nothing else. Its BPMN models come
along in the JAR. What happens to workflows which already run under the old models is not this
project's decision either. VanillaBP deploys what it finds at startup.
[`bpmn-versioning`](https://github.com/vanillabp-blueprints/bpmn-versioning-springboot) shows
how a BPMS (business process management system) treats instances of an older version.

### Configuration: three places, and which one wins

The module, this application and the environment can all set the same value. The order is the
one an assembling project needs:

|                 Set in                 |                 Wins over                 |
|----------------------------------------|-------------------------------------------|
| environment, system property           | everything                                |
| `application.yaml` of this application | the file a module brings along            |
| the module's own file                  | nothing, it carries the module's defaults |

`application.yaml` of this blueprint sets both values a module ships, and
`ConfigurationLevelsIT` reads what arrived. `rating-scale` becomes the 42 set here, not the
module's 100. `rating-provider` takes the value which the build passes in from outside.

What that means when you assemble modules you do not own: **you decide their configuration**. A
module's file says what it needs to run at all. The project which collects it says what its
environment needs. The one exception is a module's profile-specific file. It beats the module's
plain file, because there the module still talks about itself.

Early snapshots of VanillaBP 2 had it the other way round. So a project written against one of
them may rely on a module winning. It does not win any more. The framework documents the order
and that correction in
[Workflow modules in Spring Boot](https://github.com/vanillabp/adapter-platform-integration/wiki/Workflow-modules-in-Spring-Boot#configuration)
and in
[Migrating from Version 1](https://github.com/vanillabp/adapter-platform-integration/wiki/Migrating-from-version-1#a-workflow-modules-own-files-are-still-defaults).

### Shipping it

Two artifacts come out of this project, and neither of them mentions a module:

```bash
mvn install                       # the executable JAR: application/target/online-banking.jar
mvn -pl application spring-boot:build-image   # the image: online-banking:1.0.0-SNAPSHOT
```

The platform's own tooling builds the image, from the same JAR. The image carries the version
of the *application*. Which module versions went in is the business of the POM. Building it is
not part of `verify` and not part of CI. An image build downloads a builder and takes minutes,
and a test which starts a container tests Docker, not this blueprint.

Through all of it the engine stays a Maven profile. `-Pcamunda8` changes what is packaged, what
the tests run against and what the image contains. Not one line of Java changes.

### Watching it run

Once the runtime runs, somebody has to tell a quiet system from a stalled one. VanillaBP gives
the numbers and the log context for that, and neither needs a setting. And like everything
else here, it needs no line about a module.

**Every log line of a task names its workflow.** Around every task delivery and every dispatch
from the outbox, VanillaBP sets six MDC keys. MDC (mapped diagnostic context) is a set of values
which the logging library adds to every log line of the current thread. The ones to search by
are `vanillabp.workflow.module`, `vanillabp.bpmn.process` and `vanillabp.workflow.aggregate.id`.
So whatever a foreign module logs in its handler can be found by its workflow, although its team
never passed an id around. Put the keys into the log pattern of the application.
[The wiki](https://github.com/vanillabp/adapter-platform-integration/wiki/Observability#a-log-pattern-to-paste)
has a pattern to paste.

**Metrics and health appear as soon as the application brings the support of the platform.**
VanillaBP publishes its meters through Micrometer, but it does not bring Micrometer itself. This
blueprint adds none of it, so it reports no metrics and has no health endpoint. An application
which adds `spring-boot-starter-actuator` gets both: the meters in its registry, and the health
component `vanillabp` in `/actuator/health`. Which endpoint shows the meters is decided by the
Actuator, not by VanillaBP.

Two numbers to start with:

- the rate of `vanillabp.task.deliveries` per `workflow.module`. If it is zero while workflows
  normally run, then either nothing is started or nothing finishes.
- `vanillabp.outbox.pending` together with `vanillabp.outbox.oldest.pending.age`: work which the
  application committed and its BPMS did not accept yet.

Where something happened is always a tag, never part of the name of a meter. That fits a project
which assembles modules. A third module adds a value of the `workflow.module` tag, not a new
meter. So a dashboard or an alert which groups by that tag covers it without a change.
[Observability](https://github.com/vanillabp/adapter-platform-integration/wiki/Observability)
lists every meter, its tags and the question it answers.

### What comes from `module-multi` unchanged

Having two workflow modules is the subject of that blueprint, so it is not repeated here. Each
module brings an auto-configuration, names its beans after itself and keeps its resources below
a directory of its own. The application sets `name-clash-avoidance: use-prefix`, so the modules
cannot collide inside the engine.

## Delta to the base blueprint

Compared to [`module-single`](https://github.com/vanillabp-blueprints/module-single-springboot).
The modules are those of [`module-multi`](https://github.com/vanillabp-blueprints/module-multi-springboot),
and the rows which say "as in `module-multi`" come from there:

|                                           File                                           |                                                           What is different                                                           |
|------------------------------------------------------------------------------------------|---------------------------------------------------------------------------------------------------------------------------------------|
| `loan-repayment/`, `banking-commons/`                                                    | new, as in `module-multi`: the second workflow module and the library both modules use                                                |
| `loan-approval/pom.xml`, `loan-repayment/pom.xml`, `banking-commons/pom.xml`             | no parent, own group, own version, own build: JARs of another team                                                                    |
| `com/acme/...`                                                                           | the modules live in packages this application never heard of                                                                          |
| `loan-approval/src/main/java/blueprint/...`, `loan-approval/src/test/java/blueprint/...` | deleted: the classes of the base moved to `com/acme/...`                                                                              |
| `META-INF/spring/...imports`                                                             | as in `module-multi`: each module and the library bring an auto-configuration, in the packages below `com/acme`                       |
| `loan-approval/src/main/resources/loan-approval/*.yaml`                                  | as in `module-multi`: `rating-provider`, and a module file per environment                                                            |
| `loan-approval/openapi/loan-approval.yaml`                                               | as in `module-multi`: the start URL takes a `customerId`                                                                              |
| `pom.xml`                                                                                | the modules `banking-commons` and `loan-repayment`, and no version of the OpenAPI generator, because each module brings its own build |
| `application/pom.xml`                                                                    | pins the module versions in `dependencyManagement` and names the image                                                                |
| `application-camunda8.yaml`                                                              | as in `module-multi`: `name-clash-avoidance: use-prefix`                                                                              |
| `application/src/main/resources/application.yaml`                                        | tries to override two module values, and the test reads which attempt arrives                                                         |
| `application/src/test/.../ConfigurationLevelsIT.java`                                    | new: which of the three configuration levels wins                                                                                     |
| `application/src/test/.../ApplicationSmokeTest.java`                                     | unchanged, but here it tests the discovery and is more than a formality                                                               |
| `ModuleConfigurationPerProfileIT`, `BeanNamesPerModuleIT`                                | gone: profiles and bean names are `module-multi`'s subject                                                                            |

Everything inside the modules is `module-multi`, file for file. Only their coordinates, their
packages and their build belong to somebody else's release.

## Running it

Requires a JDK 21 or newer. Camunda 7 is embedded, so nothing else has to run:

```bash
mvn install verify
```

To run it on another BPMS, pick another Maven profile. Not one line of Java changes:

```bash
mvn install verify -Pcamunda8
```

Camunda 8 is a remote engine, so a cluster has to run. Its address is in
`application/src/main/resources/application-camunda8.yaml`, and the test of each module has a
copy.

[Operaton](https://operaton.org), the open source successor of Camunda 7, is embedded as well
and needs nothing else either. The BPMN files are the ones of Camunda 7, because Operaton reads
their `camunda:` attributes:

```bash
mvn install verify -Poperaton
```

[CIB seven](https://cibseven.org), a fork of Camunda 7 made by CIB software, is embedded as
well and needs nothing else either. The BPMN files are the ones of Camunda 7, because CIB seven
reads their `camunda:` attributes:

```bash
mvn install verify -Pcibseven
```

Start the application:

```bash
mvn -pl application spring-boot:run
```

Two URLs start something, one per workflow module:

```
http://localhost:8080/loan-approval/api/start?customerId=C-1001&amount=5000
http://localhost:8080/loan-repayment/api/start?customerId=C-1002&amount=6000
```

Each answers with the ID of the case it started and logs the URL which shows the result:

```
Loan approval '0f7c…' started: Ada Lovelace asks for 5,000 EUR
Credit rating of loan approval '0f7c…' is 50
Show the result -> http://localhost:8080/loan-approval/api/0f7c…
```

Both URLs belong to a module, which publishes them. This project neither knows nor declares
them.

Camunda 7 serves its own web applications, and the `camunda7` profile of this blueprint
configures a user for them. They show what was deployed, which is the shortest answer to what
is actually in this runtime: two processes, each prefixed with the module which brought it.
Where they are served and how to log in is in the
[adapter's wiki](https://github.com/vanillabp/camunda7-adapter/wiki/Cockpit-Tasklist-and-Admin).

To run the image instead of the JAR:

```bash
mvn -pl application spring-boot:build-image
docker run --rm -p 8080:8080 -e LOAN_APPROVAL_RATING_PROVIDER=schufa online-banking:1.0.0-SNAPSHOT
```

The environment variable is the third configuration level from above. You see it in the log
line which names the rating provider.

## How it works

|                             File                              |                                             Role                                             |
|---------------------------------------------------------------|----------------------------------------------------------------------------------------------|
| `application/pom.xml`                                         | the whole project: two module dependencies, their pinned versions, the adapter and the image |
| `application/src/main/resources/application.yaml`             | the database, the profile, and two override attempts whose fate the test reads               |
| `application/src/test/.../ApplicationSmokeTest.java`          | the discovery test: every declared workflow module has to be one VanillaBP wired             |
| `application/src/test/.../ConfigurationLevelsIT.java`         | which of the three configuration levels arrives                                              |
| `loan-approval/pom.xml`                                       | a foreign JAR's POM: own group, own version, own build, no parent                            |
| `loan-approval/src/main/java/com/acme/loanapproval/...`       | the module's code, in the package its team chose                                             |
| `loan-approval/src/main/resources/loan-approval/...`          | the module's BPMN files and its own configuration, below its module id                       |
| `loan-approval/src/main/resources/META-INF/spring/...imports` | what makes the module usable without this application knowing anything about it              |
| `loan-approval/src/test/java/com/acme/...`                    | the module's own test, owned by the module's team and running without this application       |

What happens at startup: Spring Boot reads the auto-configuration imports of every JAR on the
classpath. So both modules contribute their beans, entities and repositories. VanillaBP finds
the two `META-INF/workflow-module` markers, deploys the BPMN files each JAR brought, and
creates one `ProcessService` per aggregate. The application contributed the database, the
adapter and the environment. Nothing else, and nothing specific to a module.

Adding a third module takes one dependency and one version. Removing one means deleting both
lines. That is the whole promise of this blueprint, and the smoke test keeps it.

## Documentation

- [Workflow modules](https://github.com/vanillabp/adapter-platform-integration/wiki/Workflow-modules): what a workflow module is, its ID, and where its BPMN files are looked for
- [Defining a workflow module](https://github.com/vanillabp/adapter-platform-integration/wiki/Workflow-modules-in-Spring-Boot#defining-a-workflow-module): the marker file, the resource conventions and the module's own configuration files
- [Publishing a workflow module](https://github.com/vanillabp/adapter-platform-integration/wiki/Workflow-modules-in-Spring-Boot#publishing-a-workflow-module-it-brings-its-own-wiring): the auto-configuration recipe, the symptoms without it, and the names which collide once two modules meet
- [How name clashes are avoided](https://github.com/vanillabp/adapter-platform-integration/wiki/Workflow-modules#how-name-clashes-are-avoided): the three modes, and why changing the mode is a migration
- [Configuration of a workflow module](https://github.com/vanillabp/adapter-platform-integration/wiki/Workflow-modules#configuration): the file names, the profiles and the priority order
- [Workflow aggregates](https://github.com/vanillabp/adapter-platform-integration/wiki/Workflow-aggregates): why there are no process variables
- [Observability](https://github.com/vanillabp/adapter-platform-integration/wiki/Observability): every meter and its tags, the health endpoint, the MDC keys and a log pattern to paste
- the wiki of the [BPMS adapter](https://github.com/vanillabp/adapter-platform-integration/wiki/BPMS-adapters) you use: how a BPMN task has to be modelled for that engine

This blueprint is developed in the monorepo
[`blueprints`](https://github.com/vanillabp-blueprints/blueprints). This repository is a
read-only mirror, **issues and pull requests belong there.**

## Noteworthy & Contributors

[VanillaBP](https://www.github.com/vanillabp/spi-for-java) was developed by [Phactum](https://www.phactum.at) with the
intention of giving back to the community as it has benefited the community in the past.

![Phactum](./readme/phactum.png)

## License

Copyright 2026 Phactum Softwareentwicklung GmbH

Licensed under the Apache License, Version 2.0

        https://www.apache.org/licenses/LICENSE-2.0

Unless required by applicable law or agreed to in writing, software distributed under the
License is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND,
either express or implied. See the License for the specific language governing permissions
and limitations under the License.
