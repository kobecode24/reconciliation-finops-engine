# ZAP with its extra rules for headers and answers, in fixed versions. By itself ZAP downloads the newest rules at each start,
# and then a new rule could stop the pipeline without any change here. zap/scan.py builds this image
FROM zaproxy/zap-stable:2.17.1@sha256:d0fa70b1d435b883ed66ab97f8b50a5406dc75e9fbaeef80a8884293c8f9437c
ADD --chown=zap:zap --checksum=sha256:a979f7cd5d8be10e0338b417e006ec1e2f6ec79101010d570ddb5199892e921b \
    https://github.com/zaproxy/zap-extensions/releases/download/pscanrulesBeta-v50/pscanrulesBeta-beta-50.zap /zap/plugin/
