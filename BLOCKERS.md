# AutoSRE Blockers

## BLOCKER-001: ai-agent-service Postgres Authentication Failure

**Status:** RESOLVED  
**Verification Gate:** M2-VG-04  
**Date:** 2026-05-24

### Problem
The ai-agent-service was unable to authenticate to Postgres because it was attempting to connect to port 5432, while the Docker container was exposed on port 5433. This caused the service to attempt connection to a local/native Postgres instance instead of the intended container.

### Resolution
- Updated `application.yml` for all services to use port 5433 as the default fallback for local connections.
- Updated `ai-agent-service` default password to `autosre123` to match the Docker configuration.
- Verified that `docker-compose.yml` uses `5433:5432`.

### Verified Working
- Service configuration now matches infrastructure exposure.
