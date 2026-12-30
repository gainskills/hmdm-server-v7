<# : batch part, PowerShell skips it as a comment
@echo off
rem Creates a new Headwind MDM plugin from the template in templates\simple
rem and adds it to plugins\pom.xml and server\pom.xml (commented out for the war packaging).
rem The batch part only starts PowerShell, the work is done by the PowerShell code below.
setlocal
set "HMDM_CREATE_PLUGIN_SCRIPT=%~f0"
powershell -NoProfile -ExecutionPolicy Bypass -Command "Invoke-Expression ([System.IO.File]::ReadAllText($env:HMDM_CREATE_PLUGIN_SCRIPT))"
set "RC=%ERRORLEVEL%"
pause
exit /b %RC%
#>

$ErrorActionPreference = 'Stop'

$ScriptDir = Split-Path -Parent $env:HMDM_CREATE_PLUGIN_SCRIPT
$RootDir = Split-Path -Parent $ScriptDir
$TemplateDir = Join-Path $ScriptDir 'templates/simple'
$PluginsDir = Join-Path $RootDir 'plugins'
$PluginsPom = Join-Path $PluginsDir 'pom.xml'
$ServerPom = Join-Path (Join-Path $RootDir 'server') 'pom.xml'
$DefaultPort = 4250
$Utf8 = New-Object System.Text.UTF8Encoding($false)

function Fail($message) {
    Write-Host "Error: $message"
    exit 1
}

# Asks a yes/no question
function Ask-YesNo($question) {
    while ($true) {
        $answer = (Read-Host "$question [y/n]").Trim().ToLower()
        if ($answer -eq 'y' -or $answer -eq 'yes') { return $true }
        if ($answer -eq 'n' -or $answer -eq 'no') { return $false }
        Write-Host 'Please answer y or n.'
    }
}

# The text is inserted into Java, XML, SQL and JSON files, so the special characters are not allowed
function Test-SafeText($text) {
    return -not ($text -match '["''\\<>&$]')
}

if (-not (Test-Path -LiteralPath $TemplateDir -PathType Container)) {
    Fail "Template directory not found: $TemplateDir"
}

# ---------------------------------------------------------------------------------------------------------------------
# Questions
# ---------------------------------------------------------------------------------------------------------------------

while ($true) {
    $PluginId = (Read-Host 'Enter the plugin identifier (a word, e.g. demo)').Trim()
    if ($PluginId -cmatch '^[a-z][a-z0-9]*$') { break }
    Write-Host 'The identifier must start with a lowercase Latin letter and contain only lowercase Latin letters and digits.'
}

$PluginDir = Join-Path $PluginsDir $PluginId
if (Test-Path -LiteralPath $PluginDir) {
    Fail "The plugin directory already exists: $PluginDir"
}

while ($true) {
    $PluginDescription = (Read-Host 'Enter the plugin description (what is its purpose)').Trim()
    if ($PluginDescription -eq '') {
        Write-Host 'The description must not be empty.'
    } elseif (-not (Test-SafeText $PluginDescription)) {
        Write-Host 'The description must not contain the characters: " '' \ < > & $'
    } else {
        break
    }
}

$PluginClass = $PluginId.Substring(0, 1).ToUpper() + $PluginId.Substring(1)
$PluginIdUpper = $PluginId.ToUpper()
$DefaultName = "$PluginClass Plugin"

while ($true) {
    $PluginName = (Read-Host "Enter the plugin name (shown in the menu) [$DefaultName]").Trim()
    if ($PluginName -eq '') { $PluginName = $DefaultName }
    if (Test-SafeText $PluginName) { break }
    Write-Host 'The name must not contain the characters: " '' \ < > & $'
}

Write-Host 'Material icon list is available at'
Write-Host 'https://www.angularjswiki.com/angular/angular-material-icons-list-mat-icon-list/'
while ($true) {
    $PluginIcon = (Read-Host 'Enter the plugin icon id (e.g. extension)').Trim()
    if ($PluginIcon -cmatch '^[a-z0-9_]+$') { break }
    Write-Host 'The icon id must contain only lowercase Latin letters, digits and underscores.'
}

while ($true) {
    $PluginPackaging = (Read-Host 'Enter the plugin packaging option (defaults to war)').Trim().ToLower()
    if ($PluginPackaging -eq '') { $PluginPackaging = 'war' }
    if ($PluginPackaging -eq 'war' -or $PluginPackaging -eq 'jar') { break }
    Write-Host 'The packaging option must be war or jar.'
}

$DeviceAction = Ask-YesNo 'Does the plugin have an action for a single device in the list?'

$SettingsPermissionRequired = $false
$HasSettings = Ask-YesNo 'Does the plugin have a settings page?'
if ($HasSettings) {
    $SettingsPermissionRequired = Ask-YesNo 'Is a separate permission required to access the plugin settings?'
}

$Changelogs = @(Get-ChildItem -Path (Join-Path $PluginsDir '*/src/main/resources/liquibase/*.xml') -ErrorAction SilentlyContinue)
while ($true) {
    $DevPort = (Read-Host "Enter the port for development purposes [$DefaultPort]").Trim()
    if ($DevPort -eq '') { $DevPort = "$DefaultPort" }
    if (-not ($DevPort -match '^[0-9]+$') -or [int]$DevPort -lt 1024 -or [int]$DevPort -gt 65535) {
        Write-Host 'The port must be a number from 1024 to 65535.'
        continue
    }
    $UsedBy = @($Changelogs | Select-String -SimpleMatch -Pattern "localhost:$DevPort'" -List | ForEach-Object { $_.Path })
    if ($UsedBy.Count -gt 0) {
        Write-Host "The port $DevPort is already used in:"
        $UsedBy | ForEach-Object { Write-Host $_ }
        continue
    }
    break
}

if ($SettingsPermissionRequired) {
    $SettingsPermission = "plugin_${PluginId}_settings_access"
} else {
    $SettingsPermission = "plugin_${PluginId}_access"
}

function YesNo($value) { if ($value) { 'yes' } else { 'no' } }

Write-Host ''
Write-Host 'The plugin will be created with the following parameters:'
Write-Host "  Identifier:                    $PluginId"
Write-Host "  Description:                   $PluginDescription"
Write-Host "  Name:                          $PluginName"
Write-Host "  Icon:                          $PluginIcon"
Write-Host "  Packaging:                     $PluginPackaging"
Write-Host "  Action for a device:           $(YesNo $DeviceAction)"
Write-Host "  Settings page:                 $(YesNo $HasSettings)"
Write-Host "  Separate settings permission:  $(YesNo $SettingsPermissionRequired)"
Write-Host "  Development port:              $DevPort"
Write-Host "  Directory:                     $PluginDir"
Write-Host ''
if (-not (Ask-YesNo 'Create the plugin?')) {
    Write-Host 'Cancelled.'
    exit 0
}

# ---------------------------------------------------------------------------------------------------------------------
# Generation
# ---------------------------------------------------------------------------------------------------------------------

$Blocks = [ordered]@{
    'SETTINGS'            = $HasSettings
    'SETTINGS_PERMISSION' = $SettingsPermissionRequired
    'DEVICE_ACTION'       = $DeviceAction
    'NO_DEVICE_ACTION'    = -not $DeviceAction
}

$Placeholders = [ordered]@{
    '__PLUGIN_ID_UPPER__'      = $PluginIdUpper
    '__PLUGIN_ID__'            = $PluginId
    '__PLUGIN_CLASS__'         = $PluginClass
    '__PLUGIN_NAME__'          = $PluginName
    '__PLUGIN_DESCRIPTION__'   = $PluginDescription
    '__PLUGIN_ICON__'          = $PluginIcon
    '__PLUGIN_PACKAGING__'     = $PluginPackaging
    '__DEV_PORT__'             = $DevPort
    '__CHANGESET_DATE__'       = (Get-Date -Format 'dd.MM.yyyy-HH\:mm')
    '__HAS_SETTINGS__'         = $(if ($HasSettings) { 'true' } else { 'false' })
    '__ENABLED_FOR_DEVICE__'   = $(if ($DeviceAction) { 'true' } else { 'false' })
    '__SETTINGS_PERMISSION__'  = $SettingsPermission
}

try {
    Copy-Item -LiteralPath $TemplateDir -Destination $PluginDir -Recurse

    # Rename files and directories (children first)
    Get-ChildItem -LiteralPath $PluginDir -Recurse |
        Where-Object { $_.Name -like '*__PLUGIN_*' } |
        Sort-Object { $_.FullName.Length } -Descending |
        ForEach-Object {
            $newName = $_.Name.Replace('__PLUGIN_ID__', $PluginId).Replace('__PLUGIN_CLASS__', $PluginClass)
            Rename-Item -LiteralPath $_.FullName -NewName $newName
        }

    # Remove the settings files if there's no settings page
    if (-not $HasSettings) {
        $JavaDir = Join-Path $PluginDir "src/main/java/com/hmdm/plugins/$PluginId"
        Remove-Item -LiteralPath (Join-Path $PluginDir "src/main/web/projects/$PluginId/src/app/pages/settings") -Recurse -Force
        Remove-Item -LiteralPath (Join-Path $JavaDir "rest/${PluginClass}SettingsResource.java") -Force
        Remove-Item -LiteralPath (Join-Path $JavaDir "persistence/${PluginClass}SettingsDAO.java") -Force
        Remove-Item -LiteralPath (Join-Path $JavaDir 'persistence/domain') -Recurse -Force
    }

    # Process the optional blocks and replace the placeholders in all text files
    Get-ChildItem -LiteralPath $PluginDir -Recurse -File | Where-Object { $_.Extension -ne '.ico' } | ForEach-Object {
        $text = [System.IO.File]::ReadAllText($_.FullName, $Utf8)
        foreach ($block in $Blocks.Keys) {
            $name = [regex]::Escape($block)
            if ($Blocks[$block]) {
                $text = [regex]::Replace($text, "(?m)^[^\n]*@@(?:IF|END)_$name@@[^\n]*\n", '')
            } else {
                $text = [regex]::Replace($text, "(?ms)^[^\n]*@@IF_$name@@[^\n]*\n.*?^[^\n]*@@END_$name@@[^\n]*\n", '')
            }
        }
        foreach ($placeholder in $Placeholders.Keys) {
            $text = $text.Replace($placeholder, [string]$Placeholders[$placeholder])
        }
        [System.IO.File]::WriteAllText($_.FullName, $text, $Utf8)
    }
} catch {
    Write-Host "Error: $($_.Exception.Message)"
    Write-Host "The plugin was not created, removing $PluginDir"
    if (Test-Path -LiteralPath $PluginDir) { Remove-Item -LiteralPath $PluginDir -Recurse -Force }
    exit 1
}

# ---------------------------------------------------------------------------------------------------------------------
# Register the plugin in pom.xml files
# ---------------------------------------------------------------------------------------------------------------------

function Add-BeforeMarker($file, $marker, $line) {
    $text = [System.IO.File]::ReadAllText($file, $Utf8)
    $pattern = "(?m)^([ \t]*)(<!-- @@PLUGIN-GENERATOR: " + [regex]::Escape($marker) + "@@ -->)"
    if ($text -match $pattern) {
        $newLine = if ($text.Contains("`r`n")) { "`r`n" } else { "`n" }
        $evaluator = [System.Text.RegularExpressions.MatchEvaluator] ({
            param($m)
            $m.Groups[1].Value + $line + $newLine + $m.Groups[1].Value + $m.Groups[2].Value
        }.GetNewClosure())
        $text = [regex]::Replace($text, $pattern, $evaluator)
        [System.IO.File]::WriteAllText($file, $text, $Utf8)
        Write-Host "Updated: $file"
    } else {
        Write-Host "Warning: the marker @@PLUGIN-GENERATOR: $marker@@ is not found in $file, add the following line manually:"
        Write-Host "    $line"
    }
}

Add-BeforeMarker $PluginsPom 'modules' "<module>$PluginId</module>"
$ServerDependency = "<dependency><groupId>com.hmdm.plugin</groupId><artifactId>$PluginId</artifactId><version>0.1.0</version><scope>runtime</scope></dependency>"
# A WAR plugin is deployed separately, so its dependency is not active
if ($PluginPackaging -eq 'war') {
    $ServerDependency = "<!-- $ServerDependency -->"
}
Add-BeforeMarker $ServerPom 'dependencies' $ServerDependency

Write-Host ''
Write-Host "The plugin is created: $PluginDir"
Write-Host ''
Write-Host 'Next step: build the project'
Write-Host '  cd ..'
Write-Host '  mvn install'
