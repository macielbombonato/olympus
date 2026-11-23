# shellcheck shell=bash
# Analysis scope of the Java project(s), shared by bootstrap.sh (pushed as project settings, so any scanner run
# honours it) and analyze.sh (passed on every analysis). The frontend scope lives in frontend/sonar-project.properties.
# The Maven scanner also indexes non-module files of the repository root (scripts, YAML, Dockerfiles), hence the
# frontend (own project), dependency caches and generated reports in the exclusions.
SONAR_JAVA_EXCLUSIONS=${SONAR_JAVA_EXCLUSIONS:-"**/target/**,**/generated/**,**/static/ui/vendor/**,**/node_modules/**,**/.tmp/**,**/.scannerwork/**,frontend/**,quality/reports/**"}
# Mirrors the JaCoCo excludes of the parent pom.xml (docs/quality-security.md "Coverage").
SONAR_JAVA_COVERAGE_EXCLUSIONS=${SONAR_JAVA_COVERAGE_EXCLUSIONS:-"**/*Application.java,**/*Properties.java"}
