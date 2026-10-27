$ErrorActionPreference = 'Stop'
$auditRoot = (Resolve-Path (Join-Path $PSScriptRoot '../../..')).Path
$auditReport = Join-Path $auditRoot 'project/backend/target/surefire-reports/TEST-com.contesthelper.service.ContestPushServiceTest.xml'
if (-not (Test-Path -LiteralPath $auditReport)) {
    throw 'Run the backend ContestPushServiceTest first to produce the compiled classes and test dependency classpath.'
}
[xml]$auditXml = Get-Content -Raw -LiteralPath $auditReport
$auditClasspath = ($auditXml.testsuite.properties.property | Where-Object { $_.name -eq 'java.class.path' }).value
if (-not $auditClasspath) { throw 'No test classpath in the Surefire report.' }
& java '-Dfile.encoding=UTF-8' --class-path $auditClasspath (Join-Path $PSScriptRoot 'LifecycleAuditProbe.java')
if ($LASTEXITCODE -ne 0) { throw "Audit probe exited with $LASTEXITCODE" }
