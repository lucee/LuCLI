#!/usr/bin/env bats

load './test_helper.bash'

setup_file() {
    require_lucli_artifacts
}

setup() {
    setup_lucli_home
}

teardown() {
    cleanup_lucli_home
}

@test "issue #7: run command executes .cfs script with shebang" {
    local script_path
    script_path="$(mktemp "${BATS_TEST_TMPDIR}/shebang-script.XXXXXX.cfs")"
    cat > "${script_path}" << 'EOF'
#!/usr/bin/env lucli
writeOutput("shebang-script-ok");
EOF

    run_lucli run "${script_path}"
    assert_success
    assert_output_contains "shebang-script-ok"
}

@test "issue #59: aliased module subcommand help is forwarded to module showHelp" {
    local module_name module_dir
    module_name="help_route_module_${BATS_TEST_NUMBER}"
    module_dir="${LUCLI_HOME}/modules/${module_name}"

    run_lucli modules init "${module_name}" --no-git
    assert_success

    cat > "${module_dir}/Module.cfc" << 'EOF'
component {
    function main() {
        writeOutput("main");
    }

    function showHelp(string subcommand = "") {
        if (len(trim(arguments.subcommand))) {
            writeOutput("SUBCOMMAND_HELP:" & arguments.subcommand);
        } else {
            writeOutput("GLOBAL_HELP");
        }
    }
}
EOF

    run java -Dlucli.binary.name="${module_name}" -jar "${LUCLI_JAR}" migrate --help
    assert_help_exit_code
    assert_output_contains "SUBCOMMAND_HELP:migrate"
}

@test "issue #44: build.sh install target defaults to ~/.local/bin with override support" {
    run grep -F 'INSTALL_TARGET="${LUCLI_INSTALL_TARGET:-$HOME/.local/bin/lucli}"' "${LUCLI_ROOT_DIR}/build.sh"
    assert_success
}

@test "issue #44: build.sh install copies binary to resolved INSTALL_TARGET" {
    run grep -E '^    cp target/lucli "\$INSTALL_TARGET"$' "${LUCLI_ROOT_DIR}/build.sh"
    assert_success
}

@test "issue #71: pom configures JReleaser plugin to use jreleaser.yml" {
    # the plugin reads ${jreleaser.config.file}, which defaults to the root jreleaser.yml and which the release
    # workflow overrides with the generated copy
    run grep -F '<jreleaser.config.file>${project.basedir}/jreleaser.yml</jreleaser.config.file>' "${LUCLI_ROOT_DIR}/pom.xml"
    assert_success
    run grep -F '<configFile>${jreleaser.config.file}</configFile>' "${LUCLI_ROOT_DIR}/pom.xml"
    assert_success
}

@test "issue #71: release workflow invokes jreleaser with explicit config file" {
    # the workflow runs a copy of jreleaser.yml with the tap/bucket repository variables applied
    run grep -F -e '-Djreleaser.config.file=target/jreleaser-run.yml' "${LUCLI_ROOT_DIR}/.github/workflows/release.yml"
    assert_success
}

@test "issue #146: lang Module.cfc escapes literal # in writeOutput strings" {
    local file leftover
    file="${LUCLI_ROOT_DIR}/src/main/resources/modules/lang/Module.cfc"
    # CFML treats lone # as expression start; ## is the literal escape.
    # Collapse escaped hashes, then ensure no lone # remains on writeOutput lines.
    leftover=$(grep 'writeOutput' "${file}" | sed 's/##//g' | grep -c '#' || true)
    [ "${leftover}" -eq 0 ]
}
