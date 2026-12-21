# All runs use a mocked Google provider. No account, API access or resources.
mock_provider "google" {}

variables {
  project        = "catcam-example"
  region         = "asia-southeast1"
  zone           = "asia-southeast1-b"
  database_url   = "https://catcam-example-default-rtdb.asia-southeast1.firebasedatabase.app"
  image          = "asia-southeast1-docker.pkg.dev/catcam-example/catcam/api@sha256:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
  secret_version = 1
}

run "bounded_deployment" {
  command = plan
  assert {
    condition     = google_cloud_run_v2_service.api.template[0].scaling[0].min_instance_count == 0 && google_cloud_run_v2_service.api.template[0].scaling[0].max_instance_count == 2
    error_message = "The API must scale to zero and retain its instance limit."
  }
  assert {
    condition     = google_compute_instance.turn.machine_type == "e2-small" && google_compute_instance.turn.boot_disk[0].auto_delete && google_compute_instance.turn.boot_disk[0].initialize_params[0].size == 10
    error_message = "Keep relay compute and disk bounded, and remove the disk on teardown."
  }
  assert {
    condition     = google_compute_address.turn.network_tier == "STANDARD" && google_compute_instance.turn.network_interface[0].access_config[0].network_tier == "STANDARD"
    error_message = "The reserved address and relay must use the same network tier."
  }
  assert {
    condition     = length(google_compute_firewall.turn.allow) == 2 && alltrue([for rule in google_compute_firewall.turn.allow : rule.protocol == "tcp" ? rule.ports == tolist(["3478"]) : rule.protocol == "udp" && rule.ports == tolist(["3478", "49160-49200"])])
    error_message = "Expose only TURN transports and the bounded UDP allocation range."
  }
  assert {
    condition     = length(google_secret_manager_secret_iam_member.read) == 2 && alltrue([for grant in google_secret_manager_secret_iam_member.read : grant.secret_id == "catcam-turn" && grant.role == "roles/secretmanager.secretAccessor"])
    error_message = "Restrict secret grants to the API and TURN service identities."
  }
  assert {
    condition     = one([for env in google_cloud_run_v2_service.api.template[0].containers[0].env : env.value if env.name == "CATCAM_FORCE_RELAY"]) == "false"
    error_message = "Normal operation must permit direct ICE."
  }
  assert {
    condition     = one([for env in google_cloud_run_v2_service.api.template[0].containers[0].env : env.value if env.name == "CATCAM_TURN_TTL_SECONDS"]) == "3600"
    error_message = "Normal relay credentials must retain their one-hour lifetime."
  }
  assert {
    condition     = strcontains(google_compute_instance.turn.metadata_startup_script, "/versions/1:access") && !strcontains(google_compute_instance.turn.metadata_startup_script, "__VERSION__")
    error_message = "Render the pinned secret version into the VM bootstrap."
  }
  assert {
    condition     = one([for env in google_cloud_run_v2_service.api.template[0].containers[0].env : env.value_source[0].secret_key_ref[0].version if env.name == "CATCAM_TURN_SECRET"]) == "1"
    error_message = "The API and relay must use the same secret version."
  }
}

run "relay_and_rotation" {
  command = plan
  variables {
    force_relay      = true
    secret_version   = 2
    subnet_cidr      = "10.83.0.0/28"
    turn_ttl_seconds = 150
  }
  assert {
    condition     = one([for env in google_cloud_run_v2_service.api.template[0].containers[0].env : env.value if env.name == "CATCAM_FORCE_RELAY"]) == "true" && strcontains(google_compute_instance.turn.metadata_startup_script, "/versions/2:access") && google_compute_subnetwork.turn.ip_cidr_range == "10.83.0.0/28"
    error_message = "Apply explicit relay policy, secret rotation and subnet selection."
  }
}

run "reject_short_lifetime" {
  command = plan
  variables { turn_ttl_seconds = 149 }
  expect_failures = [var.turn_ttl_seconds]
}

run "reject_mutable_image" {
  command = plan
  variables { image = "asia-southeast1-docker.pkg.dev/catcam-example/catcam/api:latest" }
  expect_failures = [var.image]
}
run "reject_foreign_image" {
  command = plan
  variables { image = "asia-southeast1-docker.pkg.dev/other-project/catcam/api@sha256:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa" }
  expect_failures = [var.image]
}
run "reject_database_path" {
  command = plan
  variables { database_url = "https://catcam-example.firebaseio.com/private" }
  expect_failures = [var.database_url]
}
run "reject_secret_alias" {
  command = plan
  variables { secret_version = 0 }
  expect_failures = [var.secret_version]
}
run "reject_fractional_version" {
  command = plan
  variables { secret_version = 1.5 }
  expect_failures = [var.secret_version]
}
run "reject_wrong_zone" {
  command = plan
  variables { zone = "us-central1-a" }
  expect_failures = [google_compute_instance.turn]
}
run "reject_ipv6_subnet" {
  command = plan
  variables { subnet_cidr = "2001:db8::/64" }
  expect_failures = [var.subnet_cidr]
}
