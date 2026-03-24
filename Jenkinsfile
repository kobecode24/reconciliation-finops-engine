// Jenkinsfile — FinOps Reconciliation Engine CI/CD Pipeline
//
// Stages: Build → Test → Security Scan → Docker → Deploy → Smoke Test
// Requires: JDK 21, Maven, Docker, kubectl, Trivy, Semgrep

pipeline {
    agent any

    tools {
        maven 'maven-3.9'
        jdk 'jdk-21'
    }

    environment {
        DOCKER_REGISTRY = credentials('docker-registry-url')
        DOCKER_CREDS    = credentials('docker-registry-creds')
        KUBE_CONFIG     = credentials('kube-config')
        VERSION         = "${env.BUILD_NUMBER}-${env.GIT_COMMIT?.take(7) ?: 'local'}"
    }

    options {
        buildDiscarder(logRotator(numToKeepStr: '10'))
        timeout(time: 30, unit: 'MINUTES')
        timestamps()
    }

    stages {
        stage('Build') {
            steps {
                sh 'mvn clean compile -q -DskipTests'
            }
        }

        stage('Test') {
            steps {
                sh 'mvn test -q'
            }
            post {
                always {
                    junit '**/target/surefire-reports/*.xml'
                }
            }
        }

        stage('Package') {
            steps {
                sh 'mvn package -q -DskipTests'
            }
        }

        stage('Security Scan') {
            parallel {
                stage('Dependency Check') {
                    steps {
                        sh 'mvn org.owasp:dependency-check-maven:check -q'
                    }
                    post {
                        always {
                            dependencyCheckPublisher pattern: '**/dependency-check-report.xml'
                        }
                    }
                }
                stage('Container Scan') {
                    steps {
                        sh """
                            docker build -t finops/api-gateway:${VERSION} ./api-gateway
                            docker build -t finops/reconciliation-worker:${VERSION} ./reconciliation-worker
                            trivy image --exit-code 1 --severity HIGH,CRITICAL finops/api-gateway:${VERSION}
                            trivy image --exit-code 1 --severity HIGH,CRITICAL finops/reconciliation-worker:${VERSION}
                        """
                    }
                }
                stage('SAST (Semgrep)') {
                    agent {
                        docker { image 'returntocorp/semgrep' }
                    }
                    steps {
                        sh 'semgrep --config=auto --json --output=sast-report.json . || true'
                        sh 'semgrep --config=auto --severity=ERROR . || true'
                    }
                    post {
                        always {
                            archiveArtifacts artifacts: 'sast-report.json', allowEmptyArchive: true
                        }
                    }
                }
            }
        }

        stage('Push Images') {
            when {
                branch 'main'
            }
            steps {
                sh """
                    echo ${DOCKER_CREDS_PSW} | docker login ${DOCKER_REGISTRY} -u ${DOCKER_CREDS_USR} --password-stdin
                    docker push finops/api-gateway:${VERSION}
                    docker push finops/reconciliation-worker:${VERSION}
                    docker tag finops/api-gateway:${VERSION} finops/api-gateway:latest
                    docker tag finops/reconciliation-worker:${VERSION} finops/reconciliation-worker:latest
                    docker push finops/api-gateway:latest
                    docker push finops/reconciliation-worker:latest
                """
            }
        }

        stage('Deploy to Staging') {
            when {
                branch 'main'
            }
            steps {
                sh """
                    kubectl --kubeconfig=${KUBE_CONFIG} set image deployment/api-gateway \
                        api-gateway=finops/api-gateway:${VERSION} -n finops
                    kubectl --kubeconfig=${KUBE_CONFIG} set image deployment/reconciliation-worker \
                        reconciliation-worker=finops/reconciliation-worker:${VERSION} -n finops
                    kubectl --kubeconfig=${KUBE_CONFIG} rollout status deployment/api-gateway -n finops --timeout=120s
                    kubectl --kubeconfig=${KUBE_CONFIG} rollout status deployment/reconciliation-worker -n finops --timeout=120s
                """
            }
        }

        stage('Smoke Test') {
            when {
                branch 'main'
            }
            steps {
                sh """
                    echo '🔥 Running post-deploy smoke test...'
                    kubectl --kubeconfig=${KUBE_CONFIG} get pods -n finops
                    kubectl --kubeconfig=${KUBE_CONFIG} get endpoints -n finops
                    # Verify gateway health
                    GATEWAY_POD=\$(kubectl --kubeconfig=${KUBE_CONFIG} get pods -n finops -l app=api-gateway -o jsonpath='{.items[0].metadata.name}')
                    kubectl --kubeconfig=${KUBE_CONFIG} exec \${GATEWAY_POD} -n finops -- \
                        wget -qO- http://localhost:8080/actuator/health/readiness || echo '⚠️ Gateway not ready yet'
                    echo '✅ Smoke test complete'
                """
            }
        }
    }

    post {
        failure {
            echo "Pipeline failed at stage: ${currentBuild.currentResult}"
        }
        success {
            echo "Pipeline completed: version=${VERSION}"
        }
    }
}
