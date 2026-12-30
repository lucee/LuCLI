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

@test "cfml command exits 0 when expression succeeds" {
    run_lucli cfml 'writeOutput(1 + 2)'
    assert_success
    assert_output_contains "3"
}

@test "cfml command prints the value of a plain variable reference" {
    # Lucee compiles a bare reference as an assignment, which fails on the
    # read-only server scope.
    run_lucli cfml 'server.lucee.version'
    assert_success
    [[ "$output" =~ ^[0-9]+\.[0-9]+\.[0-9]+ ]]
}

@test "cfml command prints an expression result once" {
    run_lucli cfml '1+2'
    assert_success
    [ "$output" = "3" ]
}

@test "cfml command exits non-zero when expression throws" {
    # Regression guard: picocli was mapping the catch-block's null return
    # to exit 0, so every CFML failure reported success. Shell pipelines,
    # CI exit-code checks, and pre-commit hooks relied on this being 1.
    run_lucli cfml 'throw(message="boom")'
    assert_failure
}

@test "cfml command exits non-zero on syntax error" {
    run_lucli cfml 'this is not valid cfml'
    assert_failure
}
