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

@test "issue #141: modules help --module shows the module's help" {
    local module_name="help_module_${BATS_TEST_NUMBER}"

    run_lucli modules init "${module_name}" --no-git
    assert_success

    run_lucli modules help --module="${module_name}"
    assert_success
    assert_output_contains "${module_name}"
    assert_output_contains "main"
}

@test "issue #141: modules help -m with an unknown module fails" {
    run_lucli modules help -m no_such_module_141
    assert_failure
    assert_output_contains "not found"
}
