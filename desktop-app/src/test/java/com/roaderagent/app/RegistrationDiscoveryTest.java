package com.roaderagent.app;

import com.roaderagent.core.discovery.RegistrationRecord;
import com.roaderagent.core.settings.AppSettings;
import com.roaderagent.core.settings.ConnectorConfig;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Registration acceptance rules: current user, enabled connector, verified process and scope.
 */
class RegistrationDiscoveryTest
{
    private RegistrationRecord record()
    {
        RegistrationRecord record = new RegistrationRecord();
        record.agent = "codex";
        record.connectorId = "conn-1";
        record.nativeSessionId = "session-1";
        record.projectPath = "C:\\work\\demo";
        record.pid = 42L;
        record.processStartedAt = Instant.parse("2026-11-30T07:00:00Z").toString();
        record.executable = "C:\\Apps\\codex.exe";
        record.userName = System.getProperty("user.name");
        record.loginSession = System.getenv("SESSIONNAME");
        record.registeredAt = Instant.now().toString();
        record.processVerified = true;
        return record;
    }

    private AppSettings settings()
    {
        AppSettings settings = AppSettings.defaults();
        ConnectorConfig connector = new ConnectorConfig();
        connector.connectorId = "conn-1";
        connector.agent = "codex";
        connector.hookEnabled = true;
        settings.connectors.add(connector);
        return settings;
    }

    @Test
    void validRecordIsAccepted()
    {
        assertNull(RegistrationDiscovery.rejectReason(record(), settings()));
    }

    @Test
    void disabledConnectorOrOtherUserIsRejected()
    {
        AppSettings settings = settings();
        settings.connectors.get(0).hookEnabled = false;
        assertEquals("连接实例未启用", RegistrationDiscovery.rejectReason(record(), settings));
        AppSettings other = settings();
        other.connectors.get(0).hookEnabled = true;
        RegistrationRecord record = record();
        record.userName = "another-user";
        assertEquals("不是当前用户", RegistrationDiscovery.rejectReason(record, other));
        if (System.getenv("SESSIONNAME") != null)
        {
            RegistrationRecord session = record();
            session.userName = System.getProperty("user.name");
            session.loginSession = "another-session";
            assertEquals("不是当前 Windows 登录会话",
                    RegistrationDiscovery.rejectReason(session, other));
        }
    }

    @Test
    void unverifiedProcessAndOutOfScopeAreRejected()
    {
        RegistrationRecord record = record();
        record.processVerified = false;
        assertEquals("未确认 Codex 进程身份",
                RegistrationDiscovery.rejectReason(record, settings()));
        RegistrationRecord scoped = record();
        scoped.processVerified = true;
        AppSettings settings = settings();
        settings.connectors.get(0).workspaceScopes.add("C:\\other");
        assertEquals("超出已授权工作区",
                RegistrationDiscovery.rejectReason(scoped, settings));
    }
}
