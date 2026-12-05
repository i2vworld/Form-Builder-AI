-- Extend Form_Export_Configs with Excel Builder settings
IF NOT EXISTS (SELECT 1 FROM sys.columns WHERE object_id = OBJECT_ID('dbo.Form_Export_Configs') AND name = 'sheets_json')
BEGIN
    ALTER TABLE dbo.Form_Export_Configs ADD sheets_json NVARCHAR(MAX) NULL;
END;

IF NOT EXISTS (SELECT 1 FROM sys.columns WHERE object_id = OBJECT_ID('dbo.Form_Export_Configs') AND name = 'expand_array_rows')
BEGIN
    ALTER TABLE dbo.Form_Export_Configs ADD expand_array_rows BIT NULL;
END;

IF NOT EXISTS (SELECT 1 FROM sys.columns WHERE object_id = OBJECT_ID('dbo.Form_Export_Configs') AND name = 'show_fields_used')
BEGIN
    ALTER TABLE dbo.Form_Export_Configs ADD show_fields_used BIT NULL;
END;

IF NOT EXISTS (SELECT 1 FROM sys.columns WHERE object_id = OBJECT_ID('dbo.Form_Export_Configs') AND name = 'summary_fields_json')
BEGIN
    ALTER TABLE dbo.Form_Export_Configs ADD summary_fields_json NVARCHAR(MAX) NULL;
END;

IF NOT EXISTS (SELECT 1 FROM sys.columns WHERE object_id = OBJECT_ID('dbo.Form_Export_Configs') AND name = 'summary_extra_cols_json')
BEGIN
    ALTER TABLE dbo.Form_Export_Configs ADD summary_extra_cols_json NVARCHAR(MAX) NULL;
END;
