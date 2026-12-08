# QA helper for testing the EduAsset backend by hand.
# Load it once per PowerShell window (backend must be running on :8080):
#   Set-ExecutionPolicy -Scope Process Bypass -Force
#   . .\scripts\qa.ps1
# Then:  api custodian GET /units
#        api manager POST /reconciliation-sessions '{"roomId":"WIL-LAB-3","frequency":"ONCE"}'
# Every call prints the HTTP status, so 400/403/409 results are visible instead of thrown.

$script:QaBase = 'http://localhost:8080/api'
$script:QaEnv = Join-Path $PSScriptRoot '..\backend\.env'
$script:QaTokens = @{}
$script:QaAccounts = @{
    custodian = @('custodian@cit.edu',       'CENTRAL')
    approver  = @('inventory.staff@cit.edu', 'CENTRAL')
    manager   = @('lab.manager@cit.edu',     'LAB')
    assistant = @('lab.assistant@cit.edu',   'LAB')
}

function Get-QaToken([string]$Role) {
    if ($script:QaTokens[$Role]) { return $script:QaTokens[$Role] }
    $email, $portal = $script:QaAccounts[$Role]
    if (-not $email) { throw "Unknown role '$Role'. Use: custodian, approver, manager, assistant, none" }
    $line = Get-Content $script:QaEnv | Where-Object { $_ -like 'SEED_USER_PASSWORD=*' }
    $pw = ($line -split '=', 2)[1].Trim()
    $body = @{ email = $email; password = $pw; portal = $portal } | ConvertTo-Json
    $r = Invoke-RestMethod -Method Post -Uri "$script:QaBase/auth/login" -ContentType 'application/json' -Body $body
    $script:QaTokens[$Role] = $r.token
    return $r.token
}

# api <role|none> <METHOD> <path> [json-body]
function api {
    param([string]$Role, [string]$Method, [string]$Path, [string]$Json)
    $headers = @{}
    if ($Role -ne 'none') { $headers.Authorization = "Bearer $(Get-QaToken $Role)" }
    $args = @{ Method = $Method; Uri = "$script:QaBase$Path"; Headers = $headers; UseBasicParsing = $true }
    if ($Json) { $args.ContentType = 'application/json'; $args.Body = [Text.Encoding]::UTF8.GetBytes($Json) }
    try {
        $resp = Invoke-WebRequest @args
        $status = [int]$resp.StatusCode; $text = $resp.Content
    } catch [System.Net.WebException] {
        $r = $_.Exception.Response
        if (-not $r) { Write-Host "No response: $($_.Exception.Message)" -ForegroundColor Red; return }
        $status = [int]$r.StatusCode
        $text = (New-Object IO.StreamReader($r.GetResponseStream())).ReadToEnd()
    }
    $color = if ($status -lt 300) { 'Green' } elseif ($status -lt 500) { 'Yellow' } else { 'Red' }
    Write-Host "[$status] $Method $Path" -ForegroundColor $color
    if ($text) { try { $text | ConvertFrom-Json | ConvertTo-Json -Depth 8 } catch { $text } }
}

# incident <role> <assetId> <type> <recurring true|false> <description> [photo path]
function incident {
    param([string]$Role, [string]$AssetId, [string]$Type, [string]$Recurring, [string]$Description, [string]$Photo)
    $curlArgs = @('-s', '-w', "`n[%{http_code}] POST /incidents`n",
        '-H', "Authorization: Bearer $(Get-QaToken $Role)",
        '--form-string', "assetId=$AssetId", '--form-string', "type=$Type",
        '--form-string', "recurring=$Recurring", '--form-string', "description=$Description")
    if ($Photo) { $curlArgs += @('-F', "photo=@$Photo;type=image/jpeg") }
    & curl.exe @curlArgs "$script:QaBase/incidents"
}

Write-Host "QA helper loaded. Try: api custodian GET /units" -ForegroundColor Cyan
