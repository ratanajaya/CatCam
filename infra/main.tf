variable "project" {
  type = string
  validation {
    condition     = can(regex("^[a-z][a-z0-9-]{4,28}[a-z0-9]$", var.project)) && !startswith(var.project, "demo-")
    error_message = "Supply a hosted Google Cloud project ID, not an emulator project."
  }
}
variable "region" {
  type = string
  validation {
    condition     = can(regex("^[a-z]+-[a-z]+[0-9]+$", var.region))
    error_message = "Supply a Google Cloud region name."
  }
}
variable "zone" { type = string }
variable "database_url" {
  type = string
  validation {
    condition     = can(regex("^https://[a-z0-9-]+\\.(firebaseio\\.com|([a-z0-9-]+\\.)?firebasedatabase\\.app)$", var.database_url))
    error_message = "Use the HTTPS origin of your Realtime Database."
  }
}
variable "image" {
  type = string
  validation {
    condition     = can(regex("^${var.region}-docker\\.pkg\\.dev/${var.project}/[a-z0-9_-]+/[a-z0-9_/-]+@sha256:[a-f0-9]{64}$", var.image))
    error_message = "Supply an Artifact Registry image in the selected project and region, pinned by digest."
  }
}
variable "secret_version" {
  type = number
  validation {
    condition     = var.secret_version > 0 && floor(var.secret_version) == var.secret_version
    error_message = "Use a numbered version of the existing catcam-turn secret."
  }
}
variable "force_relay" {
  type    = bool
  default = false
}
variable "turn_ttl_seconds" {
  type    = number
  default = 3600
  validation {
    condition     = var.turn_ttl_seconds >= 150 && var.turn_ttl_seconds <= 3600 && floor(var.turn_ttl_seconds) == var.turn_ttl_seconds
    error_message = "Use an integer TURN lifetime of 150 through 3600 seconds."
  }
}
variable "subnet_cidr" {
  type    = string
  default = "10.82.0.0/28"
  validation {
    condition     = can(cidrnetmask(var.subnet_cidr)) && can(regex("/(2[0-9])$", var.subnet_cidr))
    error_message = "Use a non-overlapping IPv4 subnet with a /20 through /29 prefix."
  }
}

resource "google_service_account" "service" {
  for_each   = toset(["api", "turn"])
  account_id = "catcam-${each.key}"
}
resource "google_secret_manager_secret_iam_member" "read" {
  for_each  = google_service_account.service
  secret_id = "catcam-turn"
  role      = "roles/secretmanager.secretAccessor"
  member    = "serviceAccount:${each.value.email}"
}
resource "google_project_iam_member" "firebase" {
  for_each = toset(["roles/firebaseauth.viewer", "roles/firebasedatabase.admin"])
  project  = var.project
  role     = each.key
  member   = "serviceAccount:${google_service_account.service["api"].email}"
}

resource "google_compute_network" "turn" {
  name                    = "catcam-turn"
  auto_create_subnetworks = false
}
resource "google_compute_subnetwork" "turn" {
  name          = "catcam-turn"
  network       = google_compute_network.turn.id
  ip_cidr_range = var.subnet_cidr
}
resource "google_compute_address" "turn" {
  name         = "catcam-turn"
  network_tier = "STANDARD"
}
resource "google_compute_firewall" "turn" {
  name                    = "catcam-turn"
  network                 = google_compute_network.turn.id
  source_ranges           = ["0.0.0.0/0"]
  target_service_accounts = [google_service_account.service["turn"].email]
  allow {
    protocol = "udp"
    ports    = ["3478", "49160-49200"]
  }
  allow {
    protocol = "tcp"
    ports    = ["3478"]
  }
}
resource "google_compute_instance" "turn" {
  name         = "catcam-turn"
  machine_type = "e2-small"
  depends_on   = [google_secret_manager_secret_iam_member.read]
  boot_disk {
    auto_delete = true
    initialize_params {
      image = "debian-cloud/debian-12"
      size  = 10
      type  = "pd-balanced"
    }
  }
  network_interface {
    subnetwork = google_compute_subnetwork.turn.id
    access_config {
      nat_ip       = google_compute_address.turn.address
      network_tier = "STANDARD"
    }
  }
  service_account {
    email  = google_service_account.service["turn"].email
    scopes = ["cloud-platform"]
  }
  metadata = {
    block-project-ssh-keys = "true"
    enable-oslogin         = "TRUE"
  }
  metadata_startup_script = replace(file("${path.module}/turn.sh"), "__VERSION__", tostring(var.secret_version))
  lifecycle {
    precondition {
      condition     = startswith(var.zone, "${var.region}-")
      error_message = "The relay zone must belong to the selected region."
    }
  }
}

resource "google_cloud_run_v2_service" "api" {
  name                = "catcam-api"
  location            = var.region
  deletion_protection = false
  depends_on          = [google_project_iam_member.firebase, google_secret_manager_secret_iam_member.read]
  template {
    service_account = google_service_account.service["api"].email
    scaling {
      min_instance_count = 0
      max_instance_count = 2
    }
    containers {
      image = var.image
      env {
        name  = "GCLOUD_PROJECT"
        value = var.project
      }
      env {
        name  = "CATCAM_DATABASE_URL"
        value = var.database_url
      }
      env {
        name  = "CATCAM_TURN_URLS"
        value = "turn:${google_compute_address.turn.address}:3478?transport=udp,turn:${google_compute_address.turn.address}:3478?transport=tcp"
      }
      env {
        name  = "CATCAM_FORCE_RELAY"
        value = tostring(var.force_relay)
      }
      env {
        name  = "CATCAM_TURN_TTL_SECONDS"
        value = tostring(var.turn_ttl_seconds)
      }
      env {
        name = "CATCAM_TURN_SECRET"
        value_source {
          secret_key_ref {
            secret  = "catcam-turn"
            version = tostring(var.secret_version)
          }
        }
      }
    }
  }
}
# Clients authenticate with Firebase ID tokens at the application boundary.
resource "google_cloud_run_v2_service_iam_member" "invoker" {
  location = var.region
  name     = google_cloud_run_v2_service.api.name
  role     = "roles/run.invoker"
  member   = "allUsers"
}
output "endpoint" { value = google_cloud_run_v2_service.api.uri }
