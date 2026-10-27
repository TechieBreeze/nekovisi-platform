param(
    [string]$Maven = 'mvn.cmd',
    [string]$JavaHome = $env:JAVA_HOME,
    [switch]$Offline,
    [switch]$SkipFrontend
)
$ErrorActionPreference = 'Stop'
$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot '../../..')).Path
if ($JavaHome) { $env:JAVA_HOME = $JavaHome }
$backend = Join-Path $repoRoot 'project/backend'
$baseArgs = @('-q', '-Dfile.encoding=UTF-8')
if ($Offline) { $baseArgs += '-o' }

Push-Location $backend
try {
    New-Item -ItemType Directory -Force -Path 'target' | Out-Null
    $generator = Get-ChildItem (Join-Path $repoRoot 'docs') -Recurse -File -Filter 'make-big-feed.py' | Select-Object -First 1
    if (!$generator) { throw 'Big feed generator is missing' }
    & python $generator.FullName --teams 40 --pending 42 --out target/lifecycle-big-feed.ndjson
    if ($LASTEXITCODE) { throw 'Fixture generation failed' }

    $pureTests = Get-ChildItem src/test/java -Recurse -Filter '*Test.java' | Where-Object {
        (Get-Content $_.FullName -Raw -Encoding UTF8) -notmatch '@(SpringBootTest|WebMvcTest|DataJpaTest)'
    } | ForEach-Object { $_.BaseName }
    $selection = ($pureTests + 'LifecycleDatabaseTest') -join ','
    & $Maven @baseArgs '-DbigFeedPath=target/lifecycle-big-feed.ndjson' "-Dtest=$selection" test
    if ($LASTEXITCODE) { throw 'Unit and lifecycle database regressions failed' }

    $compatTests = 'DeleteContestCleansOjFirstTest,DeleteContestUnfreezeOrderTest,ContestsSyncAndArchiveGuardTest,RegistrationControllerFrozenResponseTest,ContestInQueryIntegrationTest,SeatServiceIntegrationTest,BatchUpsertIntegrationTest'
    $isolatedData = 'target/lifecycle-compat-' + [guid]::NewGuid().ToString('N')
    & $Maven @baseArgs "-Dtest=$compatTests" `
        '-Dspring.datasource.url=jdbc:h2:mem:compat;MODE=PostgreSQL;DB_CLOSE_DELAY=-1' `
        '-Dspring.datasource.driver-class-name=org.h2.Driver' `
        '-Dspring.datasource.username=sa' '-Dspring.datasource.password=' `
        '-Dspring.flyway.enabled=false' '-Dspring.jpa.hibernate.ddl-auto=create-drop' `
        '-Dcontesthelper.test.fixture-cleanup=false' "-Dcontesthelper.data-dir=$isolatedData" test
    if ($LASTEXITCODE) { throw 'Compatibility regressions failed' }
} finally { Pop-Location }

if (!$SkipFrontend) {
    Push-Location (Join-Path $repoRoot 'project/frontend-vue')
    try {
        & npm.cmd run test
        if ($LASTEXITCODE) { throw 'Frontend tests failed' }
        & npm.cmd run build
        if ($LASTEXITCODE) { throw 'Frontend build failed' }
    } finally { Pop-Location }
}
Write-Output 'Validation passed. PostgreSQL migrations and live OJ behavior still require separate verification.'
