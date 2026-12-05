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

@test "issue #143: deps install without lucee.json prints the error without a stack trace" {
    local project_dir
    project_dir="$(mktemp -d "${BATS_TEST_TMPDIR}/no-lucee-json.XXXXXX")"

    run_lucli_in_dir "${project_dir}" deps install
    assert_failure
    assert_output_contains "lucee.json not found"
    if [[ "${output}" == *"java.io.IOException"* || "${output}" == *"at org.lucee.lucli."* ]]; then
        echo "unexpected stack trace" >&2
        dump_lucli_output
        return 1
    fi
}
