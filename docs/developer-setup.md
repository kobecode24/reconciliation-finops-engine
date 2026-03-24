# Developer Workstation Safety Guide

> **Why this guide exists:** Running the full FinOps stack (PostgreSQL, Kafka, Temporal, MinIO, Redis, OTel) inside Docker/WSL2 alongside the JVM on a developer laptop creates a **75% RAM collision** that can freeze your entire system. Three independent forensic analyses confirmed this crash mechanism.

---

## Prerequisites

| Requirement | Minimum | Recommended |
|------------|---------|-------------|
| RAM | 16 GB | 32 GB |
| Storage | SSD (NVMe preferred) | NVMe SSD |
| OS | Windows 10/11 with WSL2 | Windows 11 23H2+ |
| Java | JDK 21 | JDK 21 (Temurin/GraalVM) |
| Docker | Docker Desktop 4.x | Docker Desktop 4.x |

---

## 1. WSL2 Memory Configuration (CRITICAL)

### The Problem

WSL2 runs Docker containers inside a Hyper-V utility VM (`vmmem` in Task Manager). By default, it balloons up to **50% of your physical RAM**:

```
16GB laptop → vmmem consumes up to 8GB
+ JVM defaults to 25% of RAM → 4GB
= 12GB committed (75%) → only 4GB left for Windows + IDE
→ Physical RAM exhausted → pagefile.sys thrashing → GC death spiral → system freeze
```

### The Fix

Create `%UserProfile%\.wslconfig` (`C:\Users\<you>\.wslconfig`):

```ini
[wsl2]
memory=4GB
processors=4
swap=0
```

**Then restart WSL2:**
```powershell
wsl --shutdown
```

| Parameter | Value | Rationale |
|-----------|-------|-----------|
| `memory=4GB` | Caps `vmmem` at 4GB | Leaves 12GB for Windows + JVM on 16GB machine |
| `processors=4` | Limits vCPUs | Prevents WSL2 from monopolizing physical cores |
| `swap=0` | Disables Linux swap | Forces OOM-kill vs silent disk thrashing |

---

## 2. Maven JVM Arguments (CRITICAL)

### Why MAVEN_OPTS Doesn't Work

The `spring-boot-maven-plugin` **forks a child JVM** to run your app. `MAVEN_OPTS` is consumed by the parent Maven process only:

```
Terminal: export MAVEN_OPTS="-Xmx2g"
  ↓
Parent JVM (mvn): -Xmx2g ← MAVEN_OPTS applied here
  ↓
spring-boot-maven-plugin: forks NEW java.exe process
  ↓
Child JVM (Spring Boot): default 25% of RAM ← MAVEN_OPTS LOST
```

### How It's Fixed

The `pom.xml` now includes `<jvmArguments>` in the plugin config:

```xml
<plugin>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-maven-plugin</artifactId>
    <configuration>
        <jvmArguments>-Xmx2g -Xms512m -XX:+UseZGC -XX:+ZGenerational</jvmArguments>
    </configuration>
</plugin>
```

**Command-line override** (if you need different settings):
```bash
mvn spring-boot:run -Dspring-boot.run.jvmArguments="-Xmx3g"
```

---

## 3. Temporal Concurrency

For constrained laptops, activate the `local` profile:

```bash
mvn spring-boot:run -pl reconciliation-worker -Dspring-profiles.active=local
```

| Profile | max-concurrent-activities | When to Use |
|---------|--------------------------|-------------|
| default | 5 | CI / staging (32GB+ RAM) |
| `local` | 2 | Developer laptop (16GB RAM) |
| `prod` | 3 | Production pods (dedicated memory) |

---

## 4. Monitoring RAM Usage

### Check if You're Thrashing

1. **Task Manager → Performance → Disk**: "Active time" should be **<50%**. If 95%+ sustained, you're thrashing.
2. **Task Manager → Performance → Memory**: "Committed" should be **less than** "Physical installed".
3. **PowerShell**:
   ```powershell
   # Check free physical memory
   (Get-CimInstance Win32_OperatingSystem).FreePhysicalMemory / 1MB
   
   # Check vmmem memory usage
   Get-Process vmmem -ErrorAction SilentlyContinue | Select-Object WorkingSet64
   ```

### Common Crash Symptoms

| Symptom | Cause | Recovery |
|---------|-------|----------|
| Mouse cursor freezes | DPC queue overwhelmed by storage ISRs | `Ctrl+Alt+Del` → Task Manager → End `java.exe` |
| IntelliJ becomes unresponsive | JVM GC thrashing over paged memory | Wait for GC to complete or kill java.exe |
| Docker containers dying | WSL2 OOM-kill (with `swap=0`) | `wsl --shutdown` then `docker-compose up -d` |
| Fan running at 100% for minutes | SSD IOPS saturated by random page reads | Let it settle or kill offending process |

---

## 5. Memory Budget Reference

### 16GB Laptop

| Component | Allocation | Source of Limit |
|-----------|------------|-----------------|
| WSL2 (Docker stack) | 4 GB | `.wslconfig` `memory=4GB` |
| JVM Heap | 2 GB | `pom.xml` `<jvmArguments>` |
| JVM Off-Heap | ~1 GB | Metaspace, thread stacks, JIT |
| Windows OS | ~3 GB | Kernel, DWM, Defender |
| IntelliJ IDEA | ~2 GB | IDE settings |
| Headroom | ~4 GB | Safety buffer |
| **Total** | **~16 GB** | |

### 32GB Laptop

| Component | Allocation | Source of Limit |
|-----------|------------|-----------------|
| WSL2 (Docker stack) | 8 GB | `.wslconfig` `memory=8GB` |
| JVM Heap | 4 GB | Override: `-Dspring-boot.run.jvmArguments="-Xmx4g"` |
| JVM Off-Heap | ~1.5 GB | Metaspace, thread stacks, JIT |
| Windows OS | ~3 GB | Kernel, DWM, Defender |
| IntelliJ IDEA | ~4 GB | IDE settings (increase Xmx) |
| Headroom | ~11 GB | Comfortable buffer |
| **Total** | **~32 GB** | |

---

## 6. Quick Start

```bash
# 1. Configure WSL2 (one-time)
# Create %UserProfile%\.wslconfig with the values above
wsl --shutdown

# 2. Start infrastructure
docker-compose up -d

# 3. Run the worker with local profile (16GB laptop)
mvn spring-boot:run -pl reconciliation-worker -Dspring-profiles.active=local

# 4. Run the worker with default profile (32GB+ machine)
mvn spring-boot:run -pl reconciliation-worker

# 5. Verify JVM settings
curl http://localhost:8081/actuator/metrics/jvm.memory.max
```
